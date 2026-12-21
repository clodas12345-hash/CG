package com.rotalucro.app

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.roundToInt

class RideVoiceSpeaker(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    @Volatile
    private var isReady = false
    @Volatile
    private var initFailed = false
    @Volatile
    private var pendingText: String? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val ptBr = Locale("pt", "BR")
            val result = tts?.setLanguage(ptBr)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts?.setSpeechRate(1.08f)
            isReady = true
            initFailed = false
            pendingText?.let { text ->
                pendingText = null
                speakRaw(text)
            }
        } else {
            isReady = false
            initFailed = true
        }
    }

    @Volatile
    private var lastSpokenMessage: String? = null
    @Volatile
    private var lastSpokenTimeMs: Long = 0L

    fun speakRideVerdict(fareBRL: Double, verdict: RideVerdict, appName: String = "") {
        val valueSpeech = formatFareForSpeech(fareBRL)
        val prefix = if (appName.isNotBlank()) "$appName: " else ""
        val message = when (verdict) {
            RideVerdict.GREEN -> "${prefix}Aceitar corrida no valor de $valueSpeech"
            RideVerdict.YELLOW -> "${prefix}Analisar corrida no valor de $valueSpeech"
            RideVerdict.RED -> "${prefix}Recusar corrida no valor de $valueSpeech"
        }
        val now = System.currentTimeMillis()
        if (message == lastSpokenMessage && (now - lastSpokenTimeMs) < 12_000L) {
            return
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
            mainHandler.post { speakRaw(message, queueMode) }
            return
        }
        if (!isReady || tts == null) {
            pendingText = message
            if (initFailed || tts == null) {
                initFailed = false
                try {
                    tts?.shutdown()
                } catch (_: Exception) {
                }
                tts = try {
                    TextToSpeech(appContext, this)
                } catch (_: Exception) {
                    null
                }
            }
            return
        }
        try {
            tts?.speak(message, queueMode, null, "ride_${System.currentTimeMillis()}")
        } catch (_: Exception) {
        }
    }

    private fun formatFareForSpeech(value: Double): String {
        val totalCents = (value.coerceAtLeast(0.0) * 100.0).roundToInt()
        val reais = totalCents / 100
        val centavos = totalCents % 100
        val reaisLabel = if (reais == 1) "1 real" else "$reais reais"
        return if (centavos == 0) {
            reaisLabel
        } else {
            val centLabel = if (centavos == 1) "1 centavo" else "$centavos centavos"
            "$reaisLabel e $centLabel"
        }
    }

    fun shutdown() {
        val task = Runnable {
            pendingText = null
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
