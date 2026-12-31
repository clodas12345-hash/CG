package com.rotalucro.app

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

class RideVoiceSpeaker(context: Context) : TextToSpeech.OnInitListener {

    data class TtsVoiceOption(
        val voiceName: String,
        val label: String,
        val isLocal: Boolean,
        val localeTag: String
    )

    companion object {
        const val SAME_RIDE_SPEECH_COOLDOWN_MS = 30_000L
        private const val SOFT_SPEECH_RATE = 1.06f
        private const val RODIZIO_PREFS = "click_certo_rodizio_voice"
        private const val KEY_LAST_RODIZIO_MS = "last_rodizio_spoken_ms"
        private const val KEY_LAST_RODIZIO_DAY = "last_rodizio_spoken_day"

        val VOICE_STYLES = listOf(
            "padrao" to "Padrão (Direta)",
            "animado" to "Animado (Estilo Waze)",
            "parceiro" to "Parceiro (Descontraído)",
            "executivo" to "Executivo (Grave e calmo)",
            "curto" to "Turbo (Ultra curto)",
            "locutor" to "Locutor (Rádio)"
        )
    }

    var onVoicesReady: ((List<TtsVoiceOption>) -> Unit)? = null

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)

    @Volatile
    private var isReady = false

    @Volatile
    private var initFailed = false
    private val pendingQueue = ArrayDeque<String>()
    private val recentSpokenByKey = ConcurrentHashMap<String, Long>()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val ptBr = Locale("pt", "BR")
            val result = tts?.setLanguage(ptBr)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallbackRes = tts?.setLanguage(Locale.getDefault())
                ClickCertoDiagLog.log("VOZ", "TTS pt-BR indisponível (code=$result), fallback=$fallbackRes")
            } else {
                ClickCertoDiagLog.log("VOZ", "TTS inicializado com sucesso (pt-BR, code=$result)")
            }
            applySofterVoiceProfile(tts, RideStorage.loadSettings(appContext), force = true)
            isReady = true
            initFailed = false
            notifyVoicesReady()
            val queued = synchronized(pendingQueue) {
                val list = pendingQueue.toList()
                pendingQueue.clear()
                list
            }
            for ((idx, text) in queued.withIndex()) {
                speakRaw(text, if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD)
            }
        } else {
            isReady = false
            initFailed = true
            ClickCertoDiagLog.log("VOZ", "ERRO ao inicializar TTS (status=$status)")
        }
    }

    private fun notifyVoicesReady() {
        val cb = onVoicesReady ?: return
        val list = getAvailablePortugueseVoices()
        mainHandler.post { cb(list) }
    }

    fun refreshVoices() {
        if (isReady && tts != null) {
            notifyVoicesReady()
        }
    }

    fun getAvailablePortugueseVoices(): List<TtsVoiceOption> {
        val engine = tts ?: return emptyList()
        val rawVoices = try {
            engine.voices
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val ptVoices = rawVoices.filter { voice ->
            voice.locale?.language?.equals("pt", ignoreCase = true) == true
        }
        if (ptVoices.isEmpty()) return emptyList()

        val sorted = ptVoices.sortedWith(
            compareBy<Voice>(
                { it.isNetworkConnectionRequired },
                { !(it.locale?.country?.equals("BR", ignoreCase = true) ?: false) },
                { -it.quality },
                { it.name ?: "" }
            )
        )

        val localCounterByRegion = HashMap<String, Int>()
        return sorted.map { v ->
            val rawName = (v.name ?: "").trim()
            val isLocal = !v.isNetworkConnectionRequired
            val country = v.locale?.country?.uppercase(Locale.ROOT).orEmpty()
            val region = if (country == "BR") "BR" else if (country.isNotEmpty()) country else "PT"
            val localeTag = v.locale?.toLanguageTag().orEmpty()
            val connTag = if (isLocal) "Local" else "Online"
            val idxKey = "$region|$connTag"
            val nextIdx = (localCounterByRegion[idxKey] ?: 0) + 1
            localCounterByRegion[idxKey] = nextIdx
            val friendlyName = formatFriendlyVoiceLabel(rawName, region, connTag, nextIdx)
            TtsVoiceOption(
                voiceName = rawName,
                label = friendlyName,
                isLocal = isLocal,
                localeTag = localeTag
            )
        }
    }

    private fun formatFriendlyVoiceLabel(rawName: String, region: String, connTag: String, index: Int): String {
        val lower = rawName.lowercase(Locale.ROOT)
        // Se for um código opaco do Google TTS (ex.: pt-br-x-ptd-local), mostra um rótulo amigável + código curto
        val googleCodeMatch = Regex("""pt-[a-z]{2}-x-([a-z0-9]+)""").find(lower)
        if (googleCodeMatch != null) {
            val code = googleCodeMatch.groupValues[1]
            val alias = when (code) {
                "afs" -> "Voz Padrão"
                "ptd" -> "Voz B"
                "pte" -> "Voz C"
                "ptf" -> "Voz D"
                "ptg" -> "Voz E"
                "pbd" -> "Voz F"
                else -> "Voz $index"
            }
            return "$region · $alias ($code · $connTag)"
        }

        // Para vozes com nome legível (ex.: Samsung / Luciana / Ricardo / Antonio)
        val cleaned = rawName
            .replace(Regex("""(?i)pt[_-]?[a-z]{2}[_-]?"""), "")
            .replace(Regex("""(?i)[_-]?(local|network|embedded|phone|compact|high|standard)$"""), "")
            .replace(Regex("""[_#-]+"""), " ")
            .trim()
        val display = if (cleaned.isNotEmpty()) {
            cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        } else {
            "Voz $index"
        }
        return "$region · $display ($connTag)"
    }

    @Volatile
    private var lastLoggedVoiceConfig: String = ""

    @Volatile
    private var appliedVoiceSig: String? = null

    private fun styleTuning(style: String): Pair<Float, Float> = when (style) {
        // (rateMultiplier, pitchMultiplier)
        "animado" -> 1.11f to 1.06f
        "parceiro" -> 1.04f to 1.01f
        "executivo" -> 0.94f to 0.90f
        "curto" -> 1.19f to 1.00f
        "locutor" -> 0.96f to 0.87f
        else -> 1.00f to 1.00f
    }

    private fun buildVoiceSignature(settings: DriverSettings): String =
        "${settings.voiceGender}|${settings.voiceName.trim()}|${settings.voiceStyle}|${settings.voicePitchPct}"

    private fun applySofterVoiceProfile(
        engine: TextToSpeech?,
        settings: DriverSettings,
        force: Boolean = false
    ) {
        if (engine == null) return
        val newSig = buildVoiceSignature(settings)
        if (!force && appliedVoiceSig == newSig) {
            return
        }
        try {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (_: Throwable) {
            try {
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            } catch (_: Throwable) {
            }
        }

        val wantMale = settings.voiceGender == "male"
        val requestedName = settings.voiceName.trim()
        var matchedExplicitGender = false
        var chosenVoiceName = "default"
        var usingExactVoice = false
        var availablePtSummary = ""

        try {
            if (requestedName.isNotEmpty()) {
                val exactVoice = engine.voices?.firstOrNull { it.name == requestedName }
                if (exactVoice != null) {
                    engine.voice = exactVoice
                    chosenVoiceName = exactVoice.name ?: requestedName
                    usingExactVoice = true
                    matchedExplicitGender = true
                }
            }
            if (!usingExactVoice) {
                val selection = selectHumanPortugueseVoice(engine, settings.voiceGender)
                matchedExplicitGender = selection.explicitMatch
                availablePtSummary = selection.availablePtSummary
                if (selection.voice != null) {
                    engine.voice = selection.voice
                    chosenVoiceName = selection.voice.name ?: "unnamed"
                }
            }
        } catch (_: Throwable) {
        }

        val basePitch = when {
            usingExactVoice -> 1.00f
            wantMale && matchedExplicitGender -> 0.94f
            wantMale -> 0.80f
            matchedExplicitGender -> 1.02f
            else -> 1.03f
        }
        val baseRate = if (wantMale && !matchedExplicitGender && !usingExactVoice) 1.00f else SOFT_SPEECH_RATE
        val (styleRateMult, stylePitchMult) = styleTuning(settings.voiceStyle)
        val userPitchMult = (settings.voicePitchPct.coerceIn(70, 130)) / 100f

        val targetPitch = (basePitch * stylePitchMult * userPitchMult).coerceIn(0.65f, 1.40f)
        val targetRate = (baseRate * styleRateMult).coerceIn(0.75f, 1.55f)

        try {
            engine.setSpeechRate(targetRate)
            engine.setPitch(targetPitch)
        } catch (_: Throwable) {
        }
        appliedVoiceSig = newSig

        val logSig = "$newSig|$chosenVoiceName|$matchedExplicitGender|$targetPitch|$targetRate"
        if (logSig != lastLoggedVoiceConfig) {
            lastLoggedVoiceConfig = logSig
            ClickCertoDiagLog.log(
                "VOZ",
                "Perfil=$newSig voz='$chosenVoiceName' exact=$usingExactVoice match=$matchedExplicitGender pitch=$targetPitch rate=$targetRate disponíveis=[$availablePtSummary]"
            )
        }
    }

    private data class VoiceSelection(
        val voice: Voice?,
        val explicitMatch: Boolean,
        val availablePtSummary: String
    )

    private fun selectHumanPortugueseVoice(engine: TextToSpeech, genderPref: String): VoiceSelection {
        val voices = try {
            engine.voices
        } catch (_: Throwable) {
            null
        } ?: return VoiceSelection(null, false, "")

        val ptVoices = voices.filter { voice ->
            voice.locale?.language?.equals("pt", ignoreCase = true) == true
        }
        if (ptVoices.isEmpty()) return VoiceSelection(null, false, "")

        val availableSummary = ptVoices
            .sortedBy { it.name ?: "" }
            .take(16)
            .joinToString(",") { it.name ?: "?" }

        val wantFemale = genderPref != "male"

        // Usa bordas de palavra/delimitador para evitar que "female" case com "male" ou "woman" case com "man".
        val femaleRegex = Regex(
            """(?<![a-z])(female|feminina|feminino|mulher|woman|luciana|francisca|camila|vitoria|vitória|leticia|letícia|mariana|fernanda|maria|juliana|amanda|bianca|gabriela|thalita|brenda|yara|joana|ines|inês|raquel|catarina|sofia)(?![a-z])|-fs-|#female|[_-]f\d{1,2}(?![a-z0-9])|smt[-_]?f\d*|pt[-_]br[-_]f(?![a-z0-9])"""
        )
        val maleRegex = Regex(
            """(?<![a-z])(male|masculina|masculino|homem|man|antonio|antônio|felipe|daniel|carlos|fabio|fábio|marcelo|ricardo|lucas|mateus|rafael|thiago|pedro|bruno|vitor|gabriel|heitor|donato|nicolau|humberto|julio|júlio|tiago|duarte|cristiano|joaquim)(?![a-z])|-ms-|#male|[_-]m\d{1,2}(?![a-z0-9])|smt[-_]?m\d*|pt[-_]br[-_]m(?![a-z0-9])"""
        )
        val likelyDefaultFemaleRegex = Regex(
            """pt-br-x-afs(?:-(?:local|network|phone|embedded))?$|google portugu[eê]s do brasil"""
        )

        fun classifyGender(voice: Voice): String {
            val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
            val featLower = try {
                voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val combined = "$nameLower $featLower"
            val hasFemale = femaleRegex.containsMatchIn(combined)
            val hasMale = maleRegex.containsMatchIn(combined)
            return when {
                hasMale && !hasFemale -> "male"
                hasFemale && !hasMale -> "female"
                else -> "unknown"
            }
        }

        fun baseScore(voice: Voice): Int {
            var score = 0
            val loc = voice.locale
            val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
            if (loc != null && loc.country.equals("BR", ignoreCase = true)) score += 120
            // Prioriza fortemente vozes locais/offline para falar instantaneamente sem atraso de rede.
            if (!voice.isNetworkConnectionRequired) score += 200 else score -= 400
            if (voice.quality >= Voice.QUALITY_HIGH) score += 60
            else if (voice.quality >= Voice.QUALITY_NORMAL) score += 25
            if (nameLower.contains("wavenet") || nameLower.contains("neural") || nameLower.contains("natural")) {
                score += 40
            }
            if (nameLower.contains("pt-br-x-") || nameLower.contains("local") || nameLower.contains("high")) {
                score += 35
            }
            if (nameLower.contains("robot") || nameLower.contains("espeak") || nameLower.contains("compact")) {
                score -= 100
            }
            return score
        }

        fun pickFor(female: Boolean, avoidVoiceName: String? = null): Pair<Voice?, Boolean> {
            val best = ptVoices.maxByOrNull { voice ->
                var score = baseScore(voice)
                val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
                val gender = classifyGender(voice)

                if (female) {
                    when (gender) {
                        "female" -> score += 1000
                        "male" -> score -= 1000
                        else -> if (likelyDefaultFemaleRegex.containsMatchIn(nameLower)) score += 120
                    }
                } else {
                    when (gender) {
                        "male" -> score += 1000
                        "female" -> score -= 1000
                        else -> {
                            if (likelyDefaultFemaleRegex.containsMatchIn(nameLower)) score -= 280
                            // Em pacotes Google pt-BR sem tag #male, ptd/pte/ptf costumam ser vozes alternativas distintas da afs.
                            if (nameLower.contains("pt-br-x-ptd") || nameLower.contains("pt-br-x-pte") || nameLower.contains("pt-br-x-ptf")) {
                                score += 180
                            }
                        }
                    }
                }

                if (avoidVoiceName != null && voice.name == avoidVoiceName) {
                    score -= 400
                }
                score
            }
            val matched = if (best == null) {
                false
            } else {
                classifyGender(best) == if (female) "female" else "male"
            }
            return best to matched
        }

        return if (wantFemale) {
            val (best, matched) = pickFor(female = true)
            VoiceSelection(best, matched, availableSummary)
        } else {
            val (femaleChoice, _) = pickFor(female = true)
            val (maleFirst, maleMatched) = pickFor(female = false)
            if (maleMatched) {
                VoiceSelection(maleFirst, true, availableSummary)
            } else if (ptVoices.size >= 2 && maleFirst != null && femaleChoice != null && maleFirst.name == femaleChoice.name) {
                val (altMale, altMatched) = pickFor(female = false, avoidVoiceName = femaleChoice.name)
                VoiceSelection(altMale ?: maleFirst, altMatched, availableSummary)
            } else {
                VoiceSelection(maleFirst, false, availableSummary)
            }
        }
    }

    @Volatile
    private var lastSpokenMessage: String? = null

    @Volatile
    private var lastSpokenTimeMs: Long = 0L

    @Volatile
    private var lastRideSpeechMs: Long = 0L

    fun buildVerdictSpeechMessage(
        fareBRL: Double,
        verdict: RideVerdict,
        appName: String = "",
        hasIntermediateStop: Boolean = false,
        isCashPayment: Boolean = false,
        hasToll: Boolean = false,
        rodizioWarning: String? = null,
        intermunicipalCity: String? = null,
        isLongTrip: Boolean = false,
        voiceStyle: String = "padrao"
    ): String {
        val valueSpeech = formatFareForSpeech(fareBRL)
        val shortValue = formatFareShortForSpeech(fareBRL)
        val trimmedApp = appName.trim()
        val appPartDa = if (trimmedApp.isNotEmpty()) {
            val prep = if (trimmedApp.lowercase(Locale.ROOT).contains("indrive")) "do" else "da"
            " $prep $trimmedApp"
        } else {
            ""
        }
        val appPartNa = if (trimmedApp.isNotEmpty()) {
            val prep = if (trimmedApp.lowercase(Locale.ROOT).contains("indrive")) "no" else "na"
            " $prep $trimmedApp"
        } else {
            ""
        }

        val core = when (voiceStyle) {
            "animado" -> when (verdict) {
                RideVerdict.GREEN -> "Boa! Corrida top de $shortValue$appPartNa, manda ver!"
                RideVerdict.YELLOW -> "Olha aí, $shortValue$appPartNa, dá uma conferida!"
                RideVerdict.RED -> "Cilada! $shortValue$appPartNa, melhor recusar!"
            }
            "parceiro" -> when (verdict) {
                RideVerdict.GREEN -> "Aí sim! $shortValue$appPartNa, vale muito!"
                RideVerdict.YELLOW -> "Fica esperto, $shortValue$appPartNa, analisa aí."
                RideVerdict.RED -> "Nem compensa, $shortValue$appPartNa, pula essa."
            }
            "executivo" -> when (verdict) {
                RideVerdict.GREEN -> "Excelente corrida. $valueSpeech$appPartNa."
                RideVerdict.YELLOW -> "Corrida para análise. $valueSpeech$appPartNa."
                RideVerdict.RED -> "Corrida abaixo da meta. $valueSpeech$appPartNa."
            }
            "curto" -> when (verdict) {
                RideVerdict.GREEN -> "Aceitar, $shortValue${if (trimmedApp.isNotEmpty()) ", $trimmedApp" else ""}"
                RideVerdict.YELLOW -> "Analisar, $shortValue${if (trimmedApp.isNotEmpty()) ", $trimmedApp" else ""}"
                RideVerdict.RED -> "Recusar, $shortValue${if (trimmedApp.isNotEmpty()) ", $trimmedApp" else ""}"
            }
            "locutor" -> when (verdict) {
                RideVerdict.GREEN -> "Atenção motorista! Boa oportunidade: $valueSpeech$appPartNa."
                RideVerdict.YELLOW -> "Atenção motorista! Analise com calma: $valueSpeech$appPartNa."
                RideVerdict.RED -> "Atenção motorista! Melhor recusar: $valueSpeech$appPartNa."
            }
            else -> when (verdict) {
                RideVerdict.GREEN -> "Aceitar corrida de $valueSpeech$appPartDa"
                RideVerdict.YELLOW -> "Analisar corrida de $valueSpeech$appPartDa"
                RideVerdict.RED -> "Recusar corrida de $valueSpeech$appPartDa"
            }
        }

        val sb = StringBuilder(core)
        if (hasIntermediateStop) sb.append(", com parada")
        if (isCashPayment) sb.append(", em dinheiro")
        if (hasToll) sb.append(", com pedágio")
        if (!intermunicipalCity.isNullOrBlank()) sb.append(", para $intermunicipalCity")
        if (isLongTrip) sb.append(if (voiceStyle == "curto") ", longa" else ", corrida longa")
        if (!rodizioWarning.isNullOrBlank()) sb.append(", $rodizioWarning")
        return sb.toString()
    }

    private fun canSpeakRodizioNow(intervalMin: Int, nowWallMs: Long): Boolean {
        if (intervalMin == 0) return true
        val prefs = appContext.getSharedPreferences(RODIZIO_PREFS, Context.MODE_PRIVATE)
        if (intervalMin < 0) {
            val todayKey = RideStorage.dayKeyFromTimestamp(nowWallMs)
            return prefs.getString(KEY_LAST_RODIZIO_DAY, null) != todayKey
        }
        val lastMs = prefs.getLong(KEY_LAST_RODIZIO_MS, 0L)
        if (lastMs <= 0L) return true
        val cooldownMs = intervalMin.coerceAtLeast(1) * 60_000L
        return (nowWallMs - lastMs) >= cooldownMs || nowWallMs < lastMs
    }

    private fun markRodizioSpoken(nowWallMs: Long) {
        val todayKey = RideStorage.dayKeyFromTimestamp(nowWallMs)
        appContext.getSharedPreferences(RODIZIO_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_RODIZIO_MS, nowWallMs)
            .putString(KEY_LAST_RODIZIO_DAY, todayKey)
            .apply()
    }

    fun speakRideVerdict(
        fareBRL: Double,
        verdict: RideVerdict,
        appName: String = "",
        rideKey: String = "",
        bypassCooldown: Boolean = false,
        hasIntermediateStop: Boolean = false,
        isCashPayment: Boolean = false,
        hasToll: Boolean = false,
        rodizioWarning: String? = null,
        rodizioVoiceIntervalMin: Int = 30,
        intermunicipalCity: String? = null,
        isLongTrip: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val shouldIncludeRodizio = !rodizioWarning.isNullOrBlank() &&
            (bypassCooldown || canSpeakRodizioNow(rodizioVoiceIntervalMin, now))
        val effectiveRodizioWarning = if (shouldIncludeRodizio) rodizioWarning else null

        val currentStyle = RideStorage.loadSettings(appContext).voiceStyle
        val message = buildVerdictSpeechMessage(
            fareBRL = fareBRL,
            verdict = verdict,
            appName = appName,
            hasIntermediateStop = hasIntermediateStop,
            isCashPayment = isCashPayment,
            hasToll = hasToll,
            rodizioWarning = effectiveRodizioWarning,
            intermunicipalCity = intermunicipalCity,
            isLongTrip = isLongTrip,
            voiceStyle = currentStyle
        )
        val effectiveKey = if (rideKey.isNotBlank()) {
            rideKey
        } else {
            "${appName.lowercase(Locale.ROOT)}|${verdict.name}|${(fareBRL.coerceAtLeast(0.0) * 100.0).roundToInt()}"
        }

        if (!bypassCooldown) {
            val it = recentSpokenByKey.entries.iterator()
            while (it.hasNext()) {
                if ((now - it.next().value) >= 60_000L) {
                    it.remove()
                }
            }
            val lastForRide = recentSpokenByKey[effectiveKey] ?: 0L
            if (lastForRide > 0L && (now - lastForRide) < SAME_RIDE_SPEECH_COOLDOWN_MS) {
                ClickCertoDiagLog.log("VOZ", "Cooldown ativo ($effectiveKey), fala ignorada")
                return
            }
            if (message == lastSpokenMessage && (now - lastSpokenTimeMs) < SAME_RIDE_SPEECH_COOLDOWN_MS) {
                ClickCertoDiagLog.log("VOZ", "Mensagem repetida nos últimos 30s, fala ignorada")
                return
            }
            recentSpokenByKey[effectiveKey] = now
        }

        if (shouldIncludeRodizio && !bypassCooldown) {
            markRodizioSpoken(now)
        }

        // Nova corrida interrompe imediatamente qualquer fala anterior para responder sem atraso.
        val queueMode = TextToSpeech.QUEUE_FLUSH
        lastSpokenMessage = message
        lastSpokenTimeMs = now
        lastRideSpeechMs = now
        speakRaw(message, queueMode)
    }

    fun speakGoingHomeAlert(distanceToHomeKm: Double? = null) {
        val style = RideStorage.loadSettings(appContext).voiceStyle
        val distPart = if (distanceToHomeKm != null && distanceToHomeKm >= 0.5) {
            val rounded = distanceToHomeKm.roundToInt().coerceAtLeast(1)
            " a $rounded ${if (rounded == 1) "quilômetro" else "quilômetros"} de casa"
        } else {
            ""
        }
        val message = when (style) {
            "animado" -> "Boa! Rumo a casa$distPart!"
            "parceiro" -> "Essa te leva pra casa$distPart."
            "curto" -> "Rumo a casa"
            else -> "Corrida rumo a casa$distPart"
        }
        speakRaw(message, TextToSpeech.QUEUE_ADD)
    }

    fun speakRiskAlert(rideKey: String = "", bypassCooldown: Boolean = false) {
        val style = RideStorage.loadSettings(appContext).voiceStyle
        val message = when (style) {
            "animado" -> "Eita, área de risco! Olha bem o valor!"
            "parceiro" -> "Fica ligado, corrida em área de risco."
            "executivo" -> "Atenção. Área de risco identificada. Analise o valor."
            "curto" -> "Área de risco, analisar"
            "locutor" -> "Atenção motorista! Área de risco identificada. Analise antes de aceitar."
            else -> "Corrida em área de risco, analisar valor"
        }
        val now = System.currentTimeMillis()
        val effectiveKey = if (rideKey.isNotBlank()) "risk|$rideKey" else "risk|default"

        if (!bypassCooldown) {
            val lastForRide = recentSpokenByKey[effectiveKey] ?: 0L
            if (lastForRide > 0L && (now - lastForRide) < SAME_RIDE_SPEECH_COOLDOWN_MS) {
                ClickCertoDiagLog.log("VOZ", "Cooldown alerta risco ativo ($effectiveKey), fala ignorada")
                return
            }
            recentSpokenByKey[effectiveKey] = now
        }

        val queueMode = if (lastSpokenTimeMs > 0L && (now - lastSpokenTimeMs) < 4_500L) {
            TextToSpeech.QUEUE_ADD
        } else {
            TextToSpeech.QUEUE_FLUSH
        }
        lastSpokenMessage = message
        lastSpokenTimeMs = now
        lastRideSpeechMs = now
        speakRaw(message, queueMode)
    }

    fun speakRadarAlert(
        distanceMeters: Int,
        maxSpeedKmh: Int,
        radarId: String = "",
        bypassCooldown: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        // Nunca atrapalha nem interrompe leitura de corrida recente
        if (!bypassCooldown && (now - lastRideSpeechMs) < 3_500L) {
            return
        }
        val stage = if (distanceMeters > 680) "far" else "near"
        val effectiveKey = if (radarId.isNotBlank()) "radar|$radarId|$stage" else "radar|sample"
        if (!bypassCooldown) {
            val lastForRadar = recentSpokenByKey[effectiveKey] ?: 0L
            if (lastForRadar > 0L && (now - lastForRadar) < 60_000L) {
                return
            }
            recentSpokenByKey[effectiveKey] = now
        }
        val roundedDist = (((distanceMeters.coerceAtLeast(50)) + 25) / 50) * 50
        val distPhrase = when {
            roundedDist >= 1000 -> {
                val km = roundedDist / 1000
                val remM = roundedDist % 1000
                if (remM == 0) {
                    "a $km quilômetro"
                } else {
                    "a $km quilômetro e $remM metros"
                }
            }
            roundedDist < 220 -> "à frente"
            else -> "a $roundedDist metros"
        }
        val style = RideStorage.loadSettings(appContext).voiceStyle
        val message = when (style) {
            "animado" -> if (maxSpeedKmh > 0) "Olho vivo! Radar $distPhrase, limite $maxSpeedKmh!" else "Olho vivo! Radar $distPhrase!"
            "parceiro" -> if (maxSpeedKmh > 0) "Cuidado, radar $distPhrase, limite $maxSpeedKmh." else "Cuidado, radar $distPhrase."
            "curto" -> if (maxSpeedKmh > 0) "Radar $distPhrase, $maxSpeedKmh" else "Radar $distPhrase"
            "locutor" -> if (maxSpeedKmh > 0) "Atenção! Radar fixo $distPhrase, limite de $maxSpeedKmh quilômetros por hora." else "Atenção! Radar fixo $distPhrase."
            else -> {
                val prefix = if (stage == "far") "Atenção, radar fixo" else "Radar fixo"
                if (maxSpeedKmh > 0) "$prefix $distPhrase, limite $maxSpeedKmh" else "$prefix $distPhrase"
            }
        }
        val queueMode = if (lastSpokenTimeMs > 0L && (now - lastSpokenTimeMs) < 4_000L) {
            TextToSpeech.QUEUE_ADD
        } else {
            TextToSpeech.QUEUE_FLUSH
        }
        lastSpokenMessage = message
        lastSpokenTimeMs = now
        speakRaw(message, queueMode, volumeFactor = 1.15f)
    }

    private fun speakRaw(message: String, queueMode: Int = TextToSpeech.QUEUE_FLUSH, volumeFactor: Float = 1.0f) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.postAtFrontOfQueue { speakRaw(message, queueMode, volumeFactor) }
            return
        }
        if (!isReady || tts == null) {
            ClickCertoDiagLog.log("VOZ", "TTS não pronto (isReady=$isReady, tts=${tts != null}, initFailed=$initFailed) -> enfileirado: \"$message\"")
            synchronized(pendingQueue) {
                if (pendingQueue.size >= 3) pendingQueue.removeFirst()
                pendingQueue.addLast(message)
            }
            if (initFailed || tts == null) {
                initFailed = false
                try {
                    tts?.shutdown()
                } catch (_: Exception) {
                }
                tts = try {
                    TextToSpeech(appContext, this)
                } catch (e: Exception) {
                    ClickCertoDiagLog.log("VOZ", "ERRO ao recriar TextToSpeech: ${e.javaClass.simpleName}")
                    null
                }
            }
            return
        }
        try {
            val settings = RideStorage.loadSettings(appContext)
            if (appliedVoiceSig != buildVoiceSignature(settings)) {
                applySofterVoiceProfile(tts, settings, force = true)
            }
            val boost = (settings.voiceVolumeBoost.coerceIn(0.5f, 3.0f) * volumeFactor).coerceIn(0.5f, 3.5f)
            val params = Bundle().apply {
                // KEY_PARAM_VOLUME: 1.0f is standard, multiplied by volumeFactor (+15% for radar)
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, boost)
            }
            val speakRes = tts?.speak(message, queueMode, params, "ride_${System.currentTimeMillis()}")
            ClickCertoDiagLog.log("VOZ", "tts.speak retorno=$speakRes (msg=\"$message\")")
        } catch (e: Exception) {
            ClickCertoDiagLog.log("VOZ", "ERRO em tts.speak: ${e.javaClass.simpleName}: ${e.message?.take(60).orEmpty()}")
        }
    }

    fun formatFareForSpeech(value: Double): String {
        val totalCents = (value.coerceAtLeast(0.0) * 100.0).roundToInt()
        val reais = totalCents / 100
        val centavos = totalCents % 100
        val reaisLabel = if (reais == 1) "1 real" else "$reais reais"
        return when {
            centavos == 0 -> reaisLabel
            centavos == 1 -> "$reaisLabel e 1 centavo"
            else -> "$reaisLabel e $centavos centavos"
        }
    }

    fun formatFareShortForSpeech(value: Double): String {
        val totalCents = (value.coerceAtLeast(0.0) * 100.0).roundToInt()
        val reais = totalCents / 100
        val centavos = totalCents % 100
        return when {
            centavos == 0 -> if (reais == 1) "1 real" else "$reais reais"
            centavos < 10 -> "$reais e zero $centavos"
            else -> "$reais e $centavos"
        }
    }

    fun shutdown() {
        val task = Runnable {
            synchronized(pendingQueue) {
                pendingQueue.clear()
            }
            recentSpokenByKey.clear()
            isReady = false
            appliedVoiceSig = null
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }
}
