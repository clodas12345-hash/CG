package com.rotalucro.app.app99

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.TextRecognizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Leitor OCR isolado para a 99 utilizando Google ML Kit.
 * Analisa regiões específicas da tela (esquerda, centro, direita ou tela cheia) em split-screen,
 * extrai linhas de texto brutas e normalizadas, e as encaminha para o App99Coordinator.
 */
class App99OcrReader {

    private val clientLock = Any()
    private var recognizer: TextRecognizer? = null
    private var isClosed: Boolean = false

    private fun getRecognizer(): TextRecognizer? {
        if (isClosed) return null
        recognizer?.let { return it }
        return synchronized(clientLock) {
            if (isClosed) return@synchronized null
            recognizer ?: try {
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                    recognizer = it
                }
            } catch (_: Throwable) {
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
    }

    fun analyzeBitmap(
        bitmap: Bitmap,
        paneBounds: Rect,
        screenWidth: Int,
        screenHeight: Int,
        packageName: String,
        source: App99Contracts.App99Source,
        onObservation: (App99Contracts.App99RawObservation) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isClosed || bitmap.isRecycled) {
            onError("Bitmap reciclado ou leitor OCR fechado")
            return
        }

        val client = getRecognizer()
        if (client == null) {
            onError("ML Kit TextRecognizer indisponível")
            return
        }

        val mappedBounds = mapScreenBoundsToBitmap(
            screenBounds = paneBounds,
            bitmapWidth = bitmap.width,
            bitmapHeight = bitmap.height,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )

        val cropped = cropBitmapSafely(bitmap, mappedBounds)
        if (cropped == null) {
            onError("Falha ao recortar região OCR")
            return
        }

        val inputImage = try {
            InputImage.fromBitmap(cropped, 0)
        } catch (t: Throwable) {
            recycleIfOwned(cropped, bitmap)
            onError("Falha InputImage: ${t.javaClass.simpleName}")
            return
        }

        try {
            client.process(inputImage)
                .addOnSuccessListener { visionText ->
                    try {
                        val lines = mutableListOf<String>()
                        for (block in visionText.textBlocks) {
                            for (line in block.lines) {
                                val t = line.text?.trim().orEmpty()
                                if (t.isNotEmpty()) {
                                    lines.add(t)
                                }
                            }
                        }
                        val observation = App99Contracts.App99RawObservation(
                            source = source,
                            packageName = packageName,
                            windowBounds = paneBounds,
                            rawLines = lines,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight
                        )
                        onObservation(observation)
                    } catch (t: Throwable) {
                        onError("Erro ao processar texto OCR: ${t.javaClass.simpleName}")
                    } finally {
                        recycleIfOwned(cropped, bitmap)
                    }
                }
                .addOnFailureListener { e ->
                    recycleIfOwned(cropped, bitmap)
                    onError("Falha ML Kit OCR: ${e.javaClass.simpleName}")
                }
        } catch (t: Throwable) {
            recycleIfOwned(cropped, bitmap)
            onError("Exceção processamento OCR: ${t.javaClass.simpleName}")
        }
    }

    private fun mapScreenBoundsToBitmap(
        screenBounds: Rect,
        bitmapWidth: Int,
        bitmapHeight: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Rect {
        if (screenWidth <= 0 || screenHeight <= 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
            return Rect(0, 0, bitmapWidth, bitmapHeight)
        }
        val scaleX = bitmapWidth.toFloat() / screenWidth.toFloat()
        val scaleY = bitmapHeight.toFloat() / screenHeight.toFloat()

        val left = (screenBounds.left * scaleX).toInt().coerceIn(0, bitmapWidth - 1)
        val top = (screenBounds.top * scaleY).toInt().coerceIn(0, bitmapHeight - 1)
        val right = (screenBounds.right * scaleX).toInt().coerceIn(left + 1, bitmapWidth)
        val bottom = (screenBounds.bottom * scaleY).toInt().coerceIn(top + 1, bitmapHeight)
        return Rect(left, top, right, bottom)
    }

    private fun cropBitmapSafely(source: Bitmap, rawBounds: Rect): Bitmap? {
        return try {
            val w = source.width
            val h = source.height
            val l = rawBounds.left.coerceIn(0, w - 1)
            val t = rawBounds.top.coerceIn(0, h - 1)
            val r = rawBounds.right.coerceIn(l + 1, w)
            val b = rawBounds.bottom.coerceIn(t + 1, h)
            val cw = r - l
            val ch = b - t
            if (cw <= 0 || ch <= 0) return null
            Bitmap.createBitmap(source, l, t, cw, ch)
        } catch (_: Throwable) {
            null
        }
    }

    private fun recycleIfOwned(candidate: Bitmap, source: Bitmap) {
        try {
            if (candidate !== source && !candidate.isRecycled) {
                candidate.recycle()
            }
        } catch (_: Throwable) {
        }
    }
}
