package com.rotalucro.app.app99

import android.graphics.Rect
import com.rotalucro.app.RideOffer
import com.rotalucro.app.DriverSettings

/**
 * Contratos, interfaces e modelos de dados para a arquitetura isolada da 99.
 * Totalmente desacoplado de RideParser e de Uber/InDrive.
 */
object App99Contracts {

    enum class App99Source(val label: String) {
        ACCESSIBILITY("A11Y"),
        OCR_LEFT("OCR-Left"),
        OCR_CENTER("OCR-Center"),
        OCR_RIGHT("OCR-Right"),
        OCR_FULL("OCR-Full")
    }

    data class App99WindowSnapshot(
        val windowId: Int,
        val packageName: String,
        val windowType: Int,
        val isActive: Boolean,
        val isFocused: Boolean,
        val layer: Int,
        val bounds: Rect,
        val rootClassName: String,
        val childCount: Int,
        val timestampMs: Long = System.currentTimeMillis()
    )

    data class App99RawObservation(
        val source: App99Source,
        val packageName: String,
        val windowBounds: Rect,
        val rawLines: List<String>,
        val screenWidth: Int,
        val screenHeight: Int,
        val timestampMs: Long = System.currentTimeMillis()
    )

    data class App99OfferCandidate(
        val offer: RideOffer,
        val source: App99Source,
        val windowBounds: Rect,
        val signature: String,
        val rideIdentityKey: String,
        val rawLines: List<String>,
        val timestampMs: Long = System.currentTimeMillis()
    )

    interface App99OutputSink {
        fun onApp99OfferDetected(candidate: App99OfferCandidate)
        fun onApp99OfferDismissed(appKey: String)
        fun onApp99StatusChanged(statusMessage: String)
    }

    interface App99DiagnosticsListener {
        fun onDiagnosticLog(tag: String, message: String)
    }
}
