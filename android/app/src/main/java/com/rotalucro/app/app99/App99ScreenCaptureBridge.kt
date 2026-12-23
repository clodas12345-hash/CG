package com.rotalucro.app.app99

import android.graphics.Bitmap
import com.rotalucro.app.ScreenCaptureOcrService

/**
 * Ponte isolada e segura para o ScreenCaptureOcrService existente.
 * Reutiliza a instância e o MediaProjection ativos sem criar duplicidade de FGS ou VirtualDisplay.
 */
class App99ScreenCaptureBridge {

    val isCaptureActive: Boolean
        get() = ScreenCaptureOcrService.isCaptureActive

    val lastCaptureError: String?
        get() = ScreenCaptureOcrService.lastCaptureError

    fun requestFrame(bypassCooldown: Boolean = false, onFrameReady: (Bitmap?, Int, Int) -> Unit): Boolean {
        if (!isCaptureActive) return false
        return ScreenCaptureOcrService.requestCaptureFrame(bypassCooldown = bypassCooldown) { frame ->
            if (frame == null) {
                onFrameReady(null, 0, 0)
            } else {
                onFrameReady(frame.bitmap, frame.screenWidth, frame.screenHeight)
            }
        }
    }
}
