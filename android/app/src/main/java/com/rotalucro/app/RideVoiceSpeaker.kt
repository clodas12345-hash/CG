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
        private const val SOFT_SPEECH_RATE = 0.94f
        private const val SOFT_SPEECH_PITCH = 0.96f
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
            applySofterVoiceProfile(tts)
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

    private fun applySofterVoiceProfile(engine: TextToSpeech?) {
        if (engine == null) return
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

        val settings = RideStorage.loadSettings(appContext)
        val wantMale = settings.voiceGender == "male"
        var matchedExplicitGender = false
        try {
            val (bestVoice, explicitMatch) = selectHumanPortugueseVoice(engine, settings.voiceGender)
            matchedExplicitGender = explicitMatch
            if (bestVoice != null) {
                engine.voice = bestVoice
            }
        } catch (_: Throwable) {
        }

        try {
            engine.setSpeechRate(SOFT_SPEECH_RATE)
            val targetPitch = when {
                wantMale && matchedExplicitGender -> 0.94f
                wantMale -> 0.78f
                else -> 0.98f
            }
            engine.setPitch(targetPitch)
        } catch (_: Throwable) {
        }
    }

    private fun selectHumanPortugueseVoice(engine: TextToSpeech, genderPref: String): Pair<Voice?, Boolean> {
        val voices = try {
            engine.voices
        } catch (_: Throwable) {
            null
        } ?: return null to false

        val ptVoices = voices.filter { voice ->
            voice.locale?.language?.equals("pt", ignoreCase = true) == true
        }
        if (ptVoices.isEmpty()) return null to false

        val wantFemale = genderPref != "male"
        val femaleHints = listOf(
            "female", "feminina", "mulher", "luciana", "francisca", "camila",
            "vitoria", "leticia", "mariana", "fernanda", "maria", "juliana",
            "amanda", "bianca", "gabriela", "thalita", "-fs-", "#female"
        )
        val maleHints = listOf(
            "male", "masculina", "homem", "antonio", "felipe", "daniel",
            "carlos", "fabio", "marcelo", "ricardo", "lucas", "mateus",
            "rafael", "thiago", "pedro", "bruno", "vitor", "gabriel",
            "heitor", "-ms-", "#male", "afs", "ptd"
        )

        fun voiceMatchesFemale(voice: Voice): Boolean {
            val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
            val featLower = try { voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty() } catch (_: Throwable) { "" }
            val combined = "$nameLower $featLower"
            return femaleHints.any { combined.contains(it) } && !maleHints.any { combined.contains(it) }
        }

        fun voiceMatchesMale(voice: Voice): Boolean {
            val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
            val featLower = try { voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty() } catch (_: Throwable) { "" }
            val combined = "$nameLower $featLower"
            return maleHints.any { combined.contains(it) }
        }

        val best = ptVoices.maxByOrNull { voice ->
            var score = 0
            val loc = voice.locale
            val nameLower = (voice.name ?: "").lowercase(Locale.ROOT)
            val isFemaleVoice = voiceMatchesFemale(voice)
            val isMaleVoice = voiceMatchesMale(voice)

            if (wantFemale) {
                if (isFemaleVoice) score += 250
                if (isMaleVoice) score -= 200
            } else {
                if (isMaleVoice) score += 250
                if (isFemaleVoice) score -= 200
            }

            if (loc != null && loc.country.equals("BR", ignoreCase = true)) score += 120
            if (!voice.isNetworkConnectionRequired) score += 80
            if (voice.quality >= Voice.QUALITY_HIGH) score += 60
            else if (voice.quality >= Voice.QUALITY_NORMAL) score += 25

            // Prioriza timbres mais naturais e humanos (Neural / Wavenet / Google / Samsung)
            if (nameLower.contains("wavenet") || nameLower.contains("neural") || nameLower.contains("natural") || nameLower.contains("network")) {
                score += 80
            }
            if (nameLower.contains("pt-br-x-") || nameLower.contains("local") || nameLower.contains("high")) {
                score += 40
            }
            if (nameLower.contains("robot") || nameLower.contains("espeak") || nameLower.contains("compact")) {
                score -= 80
            }
            score
        }
        val explicitMatch = if (best == null) {
            false
        } else if (wantFemale) {
            voiceMatchesFemale(best)
        } else {
            voiceMatchesMale(best)
        }
        return best to explicitMatch
    }

    @Volatile
    private var lastSpokenMessage: String? = null

    @Volatile
    private var lastSpokenTimeMs: Long = 0L

    fun buildVerdictSpeechMessage(
        fareBRL: Double,
        verdict: RideVerdict,
        appName: String = ""
    ): String {
        val valueSpeech = formatFareForSpeech(fareBRL)
        val phrase = when (verdict) {
            RideVerdict.GREEN -> "Aceitar corrida de $valueSpeech"
            RideVerdict.YELLOW -> "Analisar corrida de $valueSpeech"
            RideVerdict.RED -> "Recusar corrida de $valueSpeech"
        }
        val trimmedApp = appName.trim()
        return if (trimmedApp.isNotEmpty()) {
            val prep = if (trimmedApp.lowercase(Locale.ROOT).contains("indrive")) "do" else "da"
            "$phrase $prep $trimmedApp"
        } else {
            phrase
        }
    }

    fun speakRideVerdict(
        fareBRL: Double,
        verdict: RideVerdict,
        appName: String = "",
        rideKey: String = "",
        bypassCooldown: Boolean = false
    ) {
        val message = buildVerdictSpeechMessage(fareBRL, verdict, appName)
        val now = System.currentTimeMillis()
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

        val queueMode = if (lastSpokenTimeMs > 0L && (now - lastSpokenTimeMs) < 3_000L) {
            TextToSpeech.QUEUE_ADD
        } else {
            TextToSpeech.QUEUE_FLUSH
        }
        lastSpokenMessage = message
        lastSpokenTimeMs = now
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
            applySofterVoiceProfile(tts)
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
