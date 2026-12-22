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
    private val pendingQueue = ArrayDeque<String>()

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
            tts?.setSpeechRate(1.24f)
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
        }
    }

    @Volatile
    private var lastSpokenMessage: String? = null
    @Volatile
    private var lastSpokenTimeMs: Long = 0L

    fun speakRideVerdict(fareBRL: Double, verdict: RideVerdict, appName: String = "") {
        val valueSpeech = formatFareForSpeech(fareBRL)
        val prefix = if (appName.isNotBlank()) "$appName, " else ""
        val message = when (verdict) {
            RideVerdict.GREEN -> "${prefix}Aceitar, $valueSpeech"
            RideVerdict.YELLOW -> "${prefix}Analisar, $valueSpeech"
            RideVerdict.RED -> "${prefix}Recusar, $valueSpeech"
        }
        val now = System.currentTimeMillis()
        if (message == lastSpokenMessage && (now - lastSpokenTimeMs) < 1_200L) {
            return
        }
        // Se outro app tocou nos últimos 2,2s, adiciona na fila curta; caso contrário interrompe fala antiga e lê na hora
        val queueMode = if (lastSpokenTimeMs > 0L && (now - lastSpokenTimeMs) < 2_200L) {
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
        return when {
            centavos == 0 -> reaisLabel
            centavos < 10 -> "$reaisLabel e ${if (centavos == 1) "1 centavo" else "$centavos centavos"}"
            else -> "$reaisLabel e $centavos"
        }
    }

    fun shutdown() {
        val task = Runnable {
            synchronized(pendingQueue) {
                pendingQueue.clear()
            }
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
