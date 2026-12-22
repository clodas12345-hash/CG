import { Check, Copy, Download, ExternalLink, FileText } from 'lucide-react';
import { useState, useEffect } from 'react';

const KOTLIN_MULTI_WINDOW_SERVICE = `package com.rotalucro.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TabletSplitAutomationService : AccessibilityService() {

    private var pausedUntilMs: Long = 0L

    // Apps monitorados em tela dividida no tablet
    private val monitoredPackages = setOf(
        "com.ubercab.driver",
        "com.app99.driver",
        "com.taxis99.driver",
        "com.didiglobal.driver",
        "sinet.startup.inDriver"
    )

    // Apenas ESTA janela recebe o clicador autônomo (ex: InDrive)
    var clickerTargetPackage: String = "sinet.startup.inDriver"

    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Percorre TODAS as 3 janelas da tela dividida do tablet de forma independente
        for (window in windows) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg !in monitoredPackages) continue

            val bounds = Rect()
            window.getBoundsInScreen(bounds) // Coordenadas exatas desta parte da tela dividida
            val text = collectNodeText(root)

            if (detectRideOffer(text)) {
                // Calcula R$/km e R$/h, salva cartão completo (endereços, nota, tempos, valor)
                // e exibe pop-up flutuante que fecha com 1 toque para liberar o clique na corrida
                RideOverlayManager.updateOverlayForWindow(
                    pkg = pkg,
                    bounds = bounds,
                    rawText = text,
                    dismissOnSingleTap = true
                )

                // Pausa obrigatória de 10 segundos ao detectar corrida
                pausedUntilMs = System.currentTimeMillis() + 10_000L
            }
        }
    }

    // Executa clique autônomo SOMENTE dentro da janela configurada (1 das 3 partes)
    fun dispatchAutoClickInTargetPane(xRatio: Float = 0.5f, yRatio: Float = 0.6f) {
        if (System.currentTimeMillis() < pausedUntilMs) return
        val targetBounds = findWindowBounds(clickerTargetPackage) ?: return

        val clickX = targetBounds.left + targetBounds.width() * xRatio
        val clickY = targetBounds.top + targetBounds.height() * yRatio

        val path = Path().apply { moveTo(clickX, clickY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    // Arrasta de cima para baixo SOMENTE dentro da janela configurada
    fun dispatchSwipeDownInTargetPane() {
        if (System.currentTimeMillis() < pausedUntilMs) return
        val targetBounds = findWindowBounds(clickerTargetPackage) ?: return

        val centerX = targetBounds.left + targetBounds.width() * 0.5f
        val startY = targetBounds.top + targetBounds.height() * 0.25f
        val endY = targetBounds.top + targetBounds.height() * 0.72f

        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 380L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun findWindowBounds(packageName: String): Rect? {
        for (window in windows) {
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) {
                return Rect().also { window.getBoundsInScreen(it) }
            }
        }
        return null
    }

    private fun detectRideOffer(text: String): Boolean {
        val hasPrice = Regex("R\\$\\s?\\d+[,.]\\d{2}").containsMatchIn(text)
        val hasDistance = Regex("\\d+([,.]\\d+)?\\s?(km|m)").containsMatchIn(text)
        val hasAcceptWord = text.contains("Aceitar", ignoreCase = true) ||
            text.contains("Ofertar", ignoreCase = true)
        return hasPrice && hasDistance && hasAcceptWord
    }

    private fun collectNodeText(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        node.text?.let { sb.append(it).append(" ") }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { sb.append(collectNodeText(it)) }
        }
        return sb.toString()
    }

    override fun onInterrupt() {}
}`;

const KOTLIN_OCR_FALLBACK = `// Fallback real implementado em android/app/src/main/java/com/rotalucro/app/TabletSplitOcrExtractor.kt
// + ScreenCaptureOcrService.kt (MediaProjection Android 10-14 com FOREGROUND_SERVICE_MEDIA_PROJECTION)
package com.rotalucro.app

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class TabletSplitOcrExtractor {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    fun analyzeSplitRegion(
        fullScreenBitmap: Bitmap,
        paneBounds: Rect,
        region: SplitRegion, // LEFT | CENTER | RIGHT | FULL
        packageName: String,
        settings: DriverSettings,
        screenWidth: Int = fullScreenBitmap.width,
        screenHeight: Int = fullScreenBitmap.height,
        onOffer: (OcrRegionResult) -> Unit
    ) {
        // 1) Valida Bitmap (isRecycled, width/height) e mapeia limites reais da região
        val mapped = mapScreenBoundsToBitmap(paneBounds, fullScreenBitmap.width, fullScreenBitmap.height, screenWidth, screenHeight)
        val cropped = cropBitmapSafely(fullScreenBitmap, mapped) ?: return

        // 2) ML Kit OCR ordenado visualmente (topo->base, esquerda->direita)
        recognizer.process(InputImage.fromBitmap(cropped, 0))
            .addOnSuccessListener { visionText ->
                val lines = normalizeOcrLines(visionText)
                // 3) Reaproveita RideParser + fallback OCR (valor, embarque, viagem, tempo e endereços)
                val offer = extractOfferFromOcrLines(packageName, lines, region) ?: return@addOnSuccessListener
                // 4) Deduplicação por região + cálculo oficial em RideCalculator
                val calc = RideCalculator.calculate(offer, settings)
                onOffer(OcrRegionResult(region, packageName, offer, calc, lines))
            }
            .addOnCompleteListener {
                if (cropped !== fullScreenBitmap && !cropped.isRecycled) cropped.recycle()
            }
    }
}`;

const MANIFEST_XML = `<!-- AndroidManifest.xml + res/xml/accessibility_service_config.xml -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />

    <application>
        <service
            android:name=".automation.TabletSplitAutomationService"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"
            android:exported="false">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data
                android:name="android.accessibilityservice"
                android:resource="@xml/accessibility_service_config" />
        </service>
    </application>
</manifest>

<!-- Em res/xml/accessibility_service_config.xml -->
<!--
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowContentChanged|typeWindowStateChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagRetrieveInteractiveWindows|flagReportViewIds"
    android:canPerformGestures="true"
    android:canRetrieveWindowContent="true"
    android:notificationTimeout="100" />
-->`;

const AUDIT_FILES = [
  { name: '1. Uber Completo', path: '/audit/Uber_Completo.txt' },
  { name: '2. 99 Completo', path: '/audit/99_Completo.txt' },
  { name: '3. Serviços Compartilhados', path: '/audit/Servicos_Compartilhados.txt' },
  { name: '4. Acessibilidade e Janelas', path: '/audit/Acessibilidade_e_Janelas.txt' },
  { name: '5. Voz e Popup', path: '/audit/Voz_e_Popup.txt' },
  { name: '6. Configurações e Permissões', path: '/audit/Configuracoes_e_Permissoes.txt' },
  { name: '7. Relatório Comparativo', path: '/audit/Relatorio_Comparativo.txt' },
];

export function AndroidBlueprintPanel() {
  const [activeFile, setActiveFile] = useState<'service' | 'ocr' | 'manifest'>('service');
  const [copied, setCopied] = useState(false);

  const codeMap = {
    service: KOTLIN_MULTI_WINDOW_SERVICE,
    ocr: KOTLIN_OCR_FALLBACK,
    manifest: MANIFEST_XML,
  };

  const handleCopy = async () => {
    await navigator.clipboard.writeText(codeMap[activeFile]);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1800);
  };

  const handleDownloadFile = async (path: string, filename: string) => {
    try {
      const res = await fetch(path);
      const blob = await res.blob();
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      window.URL.revokeObjectURL(url);
    } catch {
      window.location.href = path;
    }
  };

  return (
    <div className="space-y-6">
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-6 space-y-4">
        <h2 className="text-lg font-semibold text-slate-900 dark:text-white">
          Arquitetura Android Nativa para Tablet com Tela Dividida em 3
        </h2>
        <p className="text-sm text-slate-600 dark:text-slate-300 leading-relaxed">
          No Android (Samsung One UI, Xiaomi MIUI/HyperOS ou Multi-Window nativo) com 3 aplicativos abertos lado a lado, a API oficial{' '}
          <code className="font-mono text-emerald-600 dark:text-emerald-400">FLAG_RETRIEVE_INTERACTIVE_WINDOWS</code>{' '}
          permite inspecionar as 3 janelas simultaneamente, calcular R$/km e R$/h em cada uma com janela flutuante própria e restringir cliques/arrastes a apenas uma das janelas.
        </p>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-4 pt-2">
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 space-y-1.5">
            <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
              01. Leitura Multi-Janela
            </h3>
            <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
              O loop sobre <code className="font-mono text-emerald-600 dark:text-emerald-400">windows</code> identifica o pacote (<code className="font-mono">Uber</code>, <code className="font-mono">99</code>, <code className="font-mono">InDrive</code>) e obtém o <code className="font-mono">Rect</code> exato de cada parte da tela dividida.
            </p>
          </div>

          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 space-y-1.5">
            <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
              02. Clicador Isolado em 1 Zona
            </h3>
            <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
              <code className="font-mono text-sky-600 dark:text-sky-400">findWindowBounds(clickerTargetPackage)</code> calcula as coordenadas do toque ou arraste somente dentro da divisão escolhida, sem interferir nas outras duas.
            </p>
          </div>

          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 space-y-1.5">
            <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
              03. Pausa Global de 10s
            </h3>
            <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
              Assim que qualquer chamada válida aparece, o serviço ativa <code className="font-mono text-amber-600 dark:text-amber-400">pausedUntilMs = now + 10_000L</code> para interromper o clicador enquanto você decide.
            </p>
          </div>
        </div>
      </section>

      {/* Auditoria Comparativa TXT Section */}
      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-6 space-y-4">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
              <FileText className="w-5 h-5 text-emerald-500" />
              Arquivos de Auditoria Comparativa (TXT)
            </h2>
            <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">
              Baixe todos os relatórios e códigos-fonte da auditoria. Você pode baixar cada módulo separadamente ou tudo em um único arquivo consolidado.
            </p>
          </div>
          <button
            type="button"
            onClick={() => handleDownloadFile('/audit/Auditoria_Completa_ClickCerto.txt', 'Auditoria_Completa_ClickCerto.txt')}
            className="px-4 py-2.5 rounded-xl bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 inline-flex items-center justify-center gap-2 transition-colors shadow-md shrink-0 cursor-pointer"
          >
            <Download className="w-4 h-4" />
            Baixar Auditoria Completa (.TXT Único)
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-2">
          {AUDIT_FILES.map((file, idx) => (
            <div key={idx} className="flex items-center justify-between p-3 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 hover:border-emerald-500/50 transition-colors">
              <div className="flex items-center gap-2.5 truncate">
                <FileText className="w-4 h-4 text-emerald-600 dark:text-emerald-400 shrink-0" />
                <span className="text-xs font-medium text-slate-800 dark:text-slate-200 truncate">{file.name}</span>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={() => window.open(file.path, '_blank')}
                  className="px-2.5 py-1 rounded-lg border border-slate-200 dark:border-slate-700 text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 inline-flex items-center gap-1 transition-colors cursor-pointer"
                >
                  <ExternalLink className="w-3 h-3" />
                  Ver
                </button>
                <button
                  type="button"
                  onClick={() => handleDownloadFile(file.path, file.path.split('/').pop() || 'audit.txt')}
                  className="px-2.5 py-1 rounded-lg bg-emerald-600 text-white text-xs font-semibold hover:bg-emerald-500 inline-flex items-center gap-1 transition-colors shadow-sm cursor-pointer"
                >
                  <Download className="w-3 h-3" />
                  Baixar
                </button>
              </div>
            </div>
          ))}
        </div>
      </section>

      <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
        <div className="px-5 py-3.5 border-b border-slate-200 dark:border-slate-800 flex flex-wrap items-center justify-between gap-3">
          <div className="inline-flex p-1 rounded-xl bg-slate-100 dark:bg-slate-800">
            <button
              type="button"
              onClick={() => setActiveFile('service')}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors ${
                activeFile === 'service'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              TabletSplitAutomationService.kt
            </button>
            <button
              type="button"
              onClick={() => setActiveFile('ocr')}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors ${
                activeFile === 'ocr'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              TabletSplitOcrExtractor.kt
            </button>
            <button
              type="button"
              onClick={() => setActiveFile('manifest')}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium transition-colors ${
                activeFile === 'manifest'
                  ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-400'
              }`}
            >
              Manifest + XML
            </button>
          </div>

          <button
            type="button"
            onClick={handleCopy}
            className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 inline-flex items-center gap-1.5 transition-colors"
          >
            {copied ? (
              <>
                <Check className="w-3.5 h-3.5 text-emerald-500" />
                Copiado
              </>
            ) : (
              <>
                <Copy className="w-3.5 h-3.5" />
                Copiar Código
              </>
            )}
          </button>
        </div>

        <pre className="p-5 overflow-x-auto text-xs font-mono leading-relaxed text-slate-800 dark:text-slate-200 bg-slate-50 dark:bg-slate-950">
          <code>{codeMap[activeFile]}</code>
        </pre>
      </section>
    </div>
  );
}
