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

    companion object {
        const val SAME_RIDE_SPEECH_COOLDOWN_MS = 30_000L
        private const val SOFT_SPEECH_RATE = 1.06f
        private const val SOFT_SPEECH_PITCH = 0.96f
        private const val RODIZIO_PREFS = "click_certo_rodizio_voice"
        private const val KEY_LAST_RODIZIO_MS = "last_rodizio_spoken_ms"
        private const val KEY_LAST_RODIZIO_DAY = "last_rodizio_spoken_day"
    }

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

    @Volatile
    private var lastLoggedVoiceConfig: String = ""

    @Volatile
    private var appliedVoiceGender: String? = null

    private fun applySofterVoiceProfile(
        engine: TextToSpeech?,
        settings: DriverSettings,
        force: Boolean = false
    ) {
        if (engine == null) return
        if (!force && appliedVoiceGender == settings.voiceGender) {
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
        var matchedExplicitGender = false
        var chosenVoiceName = "default"
        var availablePtSummary = ""
        try {
            val selection = selectHumanPortugueseVoice(engine, settings.voiceGender)
            matchedExplicitGender = selection.explicitMatch
            availablePtSummary = selection.availablePtSummary
            if (selection.voice != null) {
                engine.voice = selection.voice
                chosenVoiceName = selection.voice.name ?: "unnamed"
            }
        } catch (_: Throwable) {
        }

        val targetPitch = when {
            wantMale && matchedExplicitGender -> 0.95f
            wantMale -> 0.62f
            matchedExplicitGender -> 1.02f
            else -> 1.04f
        }
        val targetRate = if (wantMale && !matchedExplicitGender) 0.98f else SOFT_SPEECH_RATE

        try {
            engine.setSpeechRate(targetRate)
            engine.setPitch(targetPitch)
        } catch (_: Throwable) {
        }
        appliedVoiceGender = settings.voiceGender

        val sig = "${settings.voiceGender}|$chosenVoiceName|$matchedExplicitGender|$targetPitch"
        if (sig != lastLoggedVoiceConfig) {
            lastLoggedVoiceConfig = sig
            ClickCertoDiagLog.log(
                "VOZ",
                "Perfil=${settings.voiceGender} voz='$chosenVoiceName' match=$matchedExplicitGender pitch=$targetPitch rate=$targetRate disponíveis=[$availablePtSummary]"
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
        isLongTrip: Boolean = false
    ): String {
        val valueSpeech = formatFareForSpeech(fareBRL)
        val phrase = when (verdict) {
            RideVerdict.GREEN -> "Aceitar corrida de $valueSpeech"
            RideVerdict.YELLOW -> "Analisar corrida de $valueSpeech"
            RideVerdict.RED -> "Recusar corrida de $valueSpeech"
        }
        val trimmedApp = appName.trim()
        val sb = StringBuilder(
            if (trimmedApp.isNotEmpty()) {
                val prep = if (trimmedApp.lowercase(Locale.ROOT).contains("indrive")) "do" else "da"
                "$phrase $prep $trimmedApp"
            } else {
                phrase
            }
        )
        if (hasIntermediateStop) sb.append(", com parada")
        if (isCashPayment) sb.append(", em dinheiro")
        if (hasToll) sb.append(", com pedágio")
        if (!intermunicipalCity.isNullOrBlank()) sb.append(", para $intermunicipalCity")
        if (isLongTrip) sb.append(", corrida longa")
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

        val message = buildVerdictSpeechMessage(
            fareBRL = fareBRL,
            verdict = verdict,
            appName = appName,
            hasIntermediateStop = hasIntermediateStop,
            isCashPayment = isCashPayment,
            hasToll = hasToll,
            rodizioWarning = effectiveRodizioWarning,
            intermunicipalCity = intermunicipalCity,
            isLongTrip = isLongTrip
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

    fun speakRiskAlert(rideKey: String = "", bypassCooldown: Boolean = false) {
        val message = "Corrida em área de risco, analisar valor"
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
        val prefix = if (stage == "far") "Atenção, radar fixo" else "Radar fixo"
        val message = if (maxSpeedKmh > 0) {
            "$prefix $distPhrase, limite $maxSpeedKmh"
        } else {
            "$prefix $distPhrase"
        }
        val queueMode = if (lastSpokenTimeMs > 0L && (now - lastSpokenTimeMs) < 4_000L) {
            TextToSpeech.QUEUE_ADD
        } else {
            TextToSpeech.QUEUE_FLUSH
        }
        lastSpokenMessage = message
        lastSpokenTimeMs = now
        speakRaw(message, queueMode)
    }

    private fun speakRaw(message: String, queueMode: Int = TextToSpeech.QUEUE_FLUSH) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.postAtFrontOfQueue { speakRaw(message, queueMode) }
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
            if (appliedVoiceGender != settings.voiceGender) {
                applySofterVoiceProfile(tts, settings, force = true)
            }
            val boost = settings.voiceVolumeBoost.coerceIn(0.5f, 3.0f)
            val params = Bundle().apply {
                // KEY_PARAM_VOLUME: 1.0f is standard, 1.5f is +50% louder as requested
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

    fun shutdown() {
        val task = Runnable {
            synchronized(pendingQueue) {
                pendingQueue.clear()
            }
            recentSpokenByKey.clear()
            isReady = false
            appliedVoiceGender = null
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
