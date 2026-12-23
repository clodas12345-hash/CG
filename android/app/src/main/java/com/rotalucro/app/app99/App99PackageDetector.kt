package com.rotalucro.app.app99

import android.graphics.Rect
import com.rotalucro.app.DriverSettings

/**
 * Detector de pacotes e janelas da 99 independente.
 * Identifica com precisão se um pacote ou evento pertence ao ecossistema 99/DiDi
 * e classifica o tipo de janela (flutuante vs tela dividida).
 */
object App99PackageDetector {

    fun isApp99Package(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val pkg = packageName.trim().lowercase()
        return DriverSettings.is99Package(pkg) ||
            pkg.contains("app99") ||
            pkg.contains("taxis99") ||
            pkg.contains("didiglobal") ||
            pkg.contains("didichuxing") ||
            pkg.contains("sdu.didi")
    }

    fun classifyWindowType(bounds: Rect, screenWidth: Int, screenHeight: Int, winType: Int): WindowClassification {
        val fullArea = screenWidth.toLong().coerceAtLeast(1L) * screenHeight.toLong().coerceAtLeast(1L)
        val area = bounds.width().toLong().coerceAtLeast(0L) * bounds.height().toLong().coerceAtLeast(0L)
        val isFloatingOverlay = winType == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
        val isSplitPane = winType == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
            fullArea > 0L && area in 1L until (fullArea * 90L / 100L)

        return WindowClassification(
            isFloating = isFloatingOverlay,
            isSplitPane = isSplitPane,
            area = area,
            ratio = if (fullArea > 0) area.toFloat() / fullArea.toFloat() else 0f
        )
    }

    data class WindowClassification(
        val isFloating: Boolean,
        val isSplitPane: Boolean,
        val area: Long,
        val ratio: Float
    )
}
