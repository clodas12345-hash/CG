package com.rotalucro.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.location.Geocoder
import android.location.LocationManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.rotalucro.app.databinding.ActivityMainBinding
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var settingsDialogStatusText: TextView? = null
    private var voiceSpeaker: RideVoiceSpeaker? = null
    private var selectedHeatmapHour: Int? = null
    private var activeTab: Int = 1
    private var historyDirty: Boolean = true
    private var heatmapDirty: Boolean = true
    private var cachedCards: List<SavedRideCard> = emptyList()
    private var cachedHeatmapCards: List<SavedRideCard> = emptyList()

    // State mirrors for preview-matched interactive buttons
    private var selectedEvaluateOn: String = "gross"
    private var selectedVoiceGender: String = "female"
    private var selectedVoiceName: String = ""
    private var selectedVoiceStyle: String = "padrao"
    private var selectedVoicePitchPct: Int = 100
    private var installedVoiceOptions: List<RideVoiceSpeaker.TtsVoiceOption> = emptyList()
    private var suppressVoicePickerEvents: Boolean = false
    private var selectedClickerEnabled: Boolean = false
    private var selectedClickerTargetPkg: String = DriverSettings.PACKAGE_INDRIVE
    private var selectedClickerMode: ClickerMode = ClickerMode.ALTERNATE
    private var selectedIntervalSec: Int = 3
    private var selectedPauseSec: Int = 10
    private var selectedStopMode: String = "infinite"

    // Auto-Accept & São Paulo preferred hex regions state
    private var calorSubTab: String = "heat" // "heat" | "auto" | "risk"
    private var selectedHexGridMode: String = "auto" // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    private var selectedHexBrush: Int = 0
    private var selectedHexPaintAdd: Boolean = true
    private var selectedHexPencilMode: Boolean = false
    private var selectedPreferredHexKeys: Set<String> = emptySet()
    private val spHexUndoStack = java.util.ArrayDeque<Set<String>>()

    // Risk area (Área de Risco) state
    private var selectedRiskHexGridMode: String = "auto"
    private var selectedRiskHexBrush: Int = 0
    private var selectedRiskHexPaintAdd: Boolean = true
    private var selectedRiskHexPencilMode: Boolean = false
    private var selectedRiskHexKeys: Set<String> = emptySet()
    private val riskHexUndoStack = java.util.ArrayDeque<Set<String>>()
    private var suppressRiskAreaChange: Boolean = false
    private val bgUiExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var selectedAutoAcceptStartHour: Int = 18
    private var selectedAutoAcceptStartMinute: Int = 0
    private var selectedAutoAcceptEndHour: Int = 22
    private var selectedAutoAcceptEndMinute: Int = 0
    private var suppressAutoAcceptDialog: Boolean = false
    private var lastSavedPopupPosIdx: Int = -1
    private var lastSavedNightModeIdx: Int = -1
    private var suppressGoingHomeChange: Boolean = false
    private var cachedGoingHomeLat: Double = 0.0
    private var cachedGoingHomeLng: Double = 0.0
    private var suppressRadarChange: Boolean = false
    private var suppressRodizioChange: Boolean = false
    private var lastSavedRadarDistIdx: Int = -1
    private var radarUpdateDialogShownThisSession: Boolean = false
    private var selectedSpZoneFilter: String = "Todas"
    private var spRegionSearchQuery: String = ""
    private var isSpRegionsExpanded: Boolean = false

    // History filters matching preview
    private var historyAppFilter: String = "ALL" // ALL | Uber | 99 | InDrive
    private var historyDecisionFilter: String = "ALL" // ALL | ACCEPTED | REJECTED
    private var historyTagFilter: String = "ALL" // ALL | CASH | STOP | OUT_SP
    private var historyPeriodFilter: String = "ALL" // ALL | TODAY | YESTERDAY | WEEK | MONTH | CUSTOM_DAY
    private var historyCustomDayKey: String? = null // yyyy-MM-dd

    // Day comparison & hourly analysis state
    private var selectedKpiPeriod: String = "TODAY" // "TODAY" | "YESTERDAY" | "7D" | "ALL"
    private var selectedHourlyDayKey: String? = null

    // Vehicle powertrain cost state (Combustão | Híbrido | Elétrico)
    private var selectedVehicleType: String = DriverSettings.VEHICLE_COMBUSTION
    private var isProgrammaticVehicleFill: Boolean = false
    private var cachedFuelPricePerLiter: Double = 5.89
    private var cachedCombustionKmPerL: Double = 11.5
    private var cachedCombustionMaint: Double = 0.14
    private var cachedHybridKmPerL: Double = 18.5
    private var cachedHybridMaint: Double = 0.11
    private var cachedHybridElecSharePct: Int = 0
    private var cachedElectricityPriceKwh: Double = 0.85
    private var cachedElectricKmPerKwh: Double = 6.8
    private var cachedElectricMaint: Double = 0.07

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        updatePermissionStatus()
        updateRadarStatusLabel()
        val s = RideStorage.loadSettings(this)
        if (s.radarAlertEnabled && RadarMonitorController.hasLocationPermission(this)) {
            RadarMonitorController.syncState(applicationContext)
            TabletSplitAccessibilityService.syncRadarState()
            KeepAliveAutomationService.sync(applicationContext)
            triggerRegionalRadarSync(force = false)
        }
        Toast.makeText(this, "Status das permissões atualizado", Toast.LENGTH_SHORT).show()
    }

    private val batteryOptLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        updatePermissionStatus()
        if (!isBatteryUnrestricted()) {
            openAppInfoForBattery()
        } else {
            Toast.makeText(this, "Segundo plano liberado (Sem restrição)", Toast.LENGTH_SHORT).show()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        ClickCertoDiagLog.log(
            "OCR",
            "Retorno MediaProjectionLauncher: resultCode=${result.resultCode}, data=${data != null}"
        )
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureOcrService.start(applicationContext, result.resultCode, data)
            Toast.makeText(
                this,
                "Iniciando captura OCR 99... aguarde confirmação de status.",
                Toast.LENGTH_SHORT
            ).show()
            updateOcrToggleButtonLabel()
            updatePermissionStatus()
        } else {
            Toast.makeText(
                this,
                "Captura OCR 99 não autorizada pelo usuário (resultCode=${result.resultCode}).",
                Toast.LENGTH_LONG
            ).show()
            updateOcrToggleButtonLabel()
            updatePermissionStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyResponsiveLayout(resources.configuration)

        setupSpinners()
        setupInteractiveControls()
        loadCurrentSettings()
        setupCostBreakdownWatchers()
        binding.hexHeatmapView.onZoneSelected = { zone ->
            showSelectedHexZoneDetail(zone)
        }
        setupSpHexAndAutoAcceptControls()
        refreshHistoryAndHeatmap()
        voiceSpeaker = RideVoiceSpeaker(this).also { speaker ->
            speaker.onVoicesReady = { options ->
                populateTtsVoiceSpinner(options)
            }
        }
        KeepAliveAutomationService.sync(applicationContext)

        setupTabs()

        // Botão VOLTAR do Android:
        // - Em qualquer aba interna (Clicador, Histórico, Mapa de Calor) -> volta para a tela inicial (Ganhos).
        // - Já estando na tela inicial (Ganhos) -> NÃO fecha, NÃO minimiza e NÃO sai do app.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTab != 1) {
                    binding.navGanhos.performClick()
                }
                // Quando já está na tela inicial (tab 1), apenas consome o evento para manter o app aberto.
            }
        })

        binding.ivHeaderLogo.setOnClickListener {
            showLargeLogoDialog()
        }

        binding.layoutAppTitleTrigger.setOnClickListener {
            showAboutDialog()
        }

        binding.btnSettingsGear.setOnClickListener {
            showDeviceSettingsDialog()
        }

        binding.btnHelpWithGoals.setOnClickListener {
            showGoalWizardDialog()
        }

        binding.btnResetDefaults.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Restaurar padrão")
                .setMessage("Deseja restaurar as metas do semáforo e os custos do veículo para os valores padrão?")
                .setPositiveButton("Restaurar") { _, _ ->
                    val defaults = DriverSettings()
                    selectedEvaluateOn = defaults.evaluateOn
                    selectedVoiceGender = defaults.voiceGender
                    selectedVoiceName = defaults.voiceName
                    selectedVoiceStyle = defaults.voiceStyle
                    selectedVoicePitchPct = defaults.voicePitchPct
                    selectedVehicleType = defaults.vehicleType
                    cachedFuelPricePerLiter = defaults.fuelPricePerLiter
                    cachedCombustionKmPerL = defaults.consumptionKmPerLiter
                    cachedCombustionMaint = defaults.maintenancePerKm
                    cachedHybridKmPerL = defaults.hybridConsumptionKmPerLiter
                    cachedHybridMaint = defaults.hybridMaintenancePerKm
                    cachedHybridElecSharePct = defaults.hybridElectricSharePct
                    cachedElectricityPriceKwh = defaults.electricityPricePerKwh
                    cachedElectricKmPerKwh = defaults.electricEfficiencyKmPerKwh
                    cachedElectricMaint = defaults.electricMaintenancePerKm
                    binding.etMinPerKm.setText(formatCompactDecimal(defaults.minPerKmGreen))
                    binding.etMinPerKmYellow.setText(formatCompactDecimal(defaults.minPerKmYellow))
                    binding.etMinPerHour.setText(formatCompactDecimal(defaults.minPerHourGreen))
                    binding.etMinPerHourYellow.setText(formatCompactDecimal(defaults.minPerHourYellow))
                    applyVehicleInputsForType(selectedVehicleType)
                    updateEvalModeButtons()
                    updateVoiceGenderButtons()
                    updateVehicleTypeButtons()
                    updateComputedCostPerKmLabel()
                    val updated = collectSettingsFromUi()
                    RideStorage.saveSettings(this, updated)
                    refreshHistoryAndHeatmap()
                    Toast.makeText(this, "Metas restauradas para o padrão", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        binding.btnClearHistory.setOnClickListener {
            val nowMs = System.currentTimeMillis()
            val matchingCount = cachedCards.count { c ->
                val appMatch = historyAppFilter == "ALL" || c.offer.appName.equals(historyAppFilter, ignoreCase = true)
                val decMatch = RideStorage.matchesDecisionFilter(c.decision, historyDecisionFilter)
                val periodMatch = RideStorage.matchesHistoryPeriod(
                    c.offer.timestamp,
                    historyPeriodFilter,
                    historyCustomDayKey,
                    nowMs
                )
                appMatch && decMatch && periodMatch
            }
            if (matchingCount == 0) {
                Toast.makeText(this, "Nenhuma corrida neste filtro para limpar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val appDesc = if (historyAppFilter == "ALL") "todos os apps" else historyAppFilter
            val decDesc = when (historyDecisionFilter) {
                "ACCEPTED" -> "somente corridas aceitas"
                "REJECTED" -> "somente corridas recusadas/ignoradas"
                else -> "todas as corridas (aceitas, recusadas e ignoradas)"
            }
            val periodDesc = describeActiveHistoryPeriod(nowMs)
            val msg = "Deseja limpar $decDesc de $appDesc no período \"$periodDesc\" ($matchingCount registro${if (matchingCount == 1) "" else "s"})? As demais e o mapa de calor continuarão salvos."
            AlertDialog.Builder(this)
                .setTitle("Limpar histórico")
                .setMessage(msg)
                .setPositiveButton("Limpar") { _, _ ->
                    val removed = RideStorage.clearFilteredCards(
                        context = this,
                        appFilter = historyAppFilter,
                        decisionFilter = historyDecisionFilter,
                        periodFilter = historyPeriodFilter,
                        customDayKey = historyCustomDayKey
                    )
                    refreshHistoryAndHeatmap()
                    Toast.makeText(this, "$removed registro${if (removed == 1) "" else "s"} removido${if (removed == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        binding.btnSaveConfigGanhos.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            KeepAliveAutomationService.sync(applicationContext)
            RadarMonitorController.syncState(applicationContext)
            TabletSplitAccessibilityService.syncRadarState()
            refreshHistoryAndHeatmap()
            if (updated.goingHomeAddress.isNotBlank() && !RideStorage.hasValidGoingHomeCoords(updated)) {
                geocodeGoingHomeAddressAsync(updated.goingHomeAddress)
            }
            val activeApps = listOfNotNull(
                if (updated.readUberEnabled) "Uber" else null,
                if (updated.read99Enabled) "99" else null,
                if (updated.readInDriveEnabled) "InDrive" else null
            )
            val msg = if (activeApps.isEmpty()) {
                "Metas salvas — nenhum app marcado para leitura"
            } else {
                "Metas salvas — lendo: ${activeApps.joinToString(", ")}"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveConfigClicador.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            TabletSplitAccessibilityService.reloadClickerSteps()
            KeepAliveAutomationService.sync(applicationContext)
            updateClickerStepsSummary(updated.clickerSteps)
            Toast.makeText(this, "Configurações do clicador salvas com sucesso", Toast.LENGTH_SHORT).show()
        }

        val initialTab = intent?.getIntExtra("open_tab", -1) ?: -1
        if (initialTab in 1..5) {
            when (initialTab) {
                2 -> binding.navClicador.performClick()
                3 -> binding.navHistorico.performClick()
                4 -> binding.navCalor.performClick()
                5 -> binding.navRadar.performClick()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.getIntExtra("open_tab", -1)) {
            2 -> binding.navClicador.performClick()
            3 -> binding.navHistorico.performClick()
            4 -> binding.navCalor.performClick()
            5 -> binding.navRadar.performClick()
        }
    }

    override fun onResume() {
        super.onResume()
        voiceSpeaker?.refreshVoices()
        if (activeTab == 4) {
            when (calorSubTab) {
                "auto" -> binding.spHexPickerMapView.onResume()
                "risk" -> binding.spRiskHexPickerMapView.onResume()
                else -> binding.hexHeatmapView.onResume()
            }
        }
        val latestSettings = RideStorage.loadSettings(this)
        selectedClickerEnabled = latestSettings.clickerEnabled
        if (selectedRiskHexKeys != latestSettings.riskHexKeys ||
            binding.switchRiskAlertEnabled.isChecked != latestSettings.riskAreaAlertEnabled
        ) {
            selectedRiskHexKeys = latestSettings.riskHexKeys
            suppressRiskAreaChange = true
            binding.switchRiskAlertEnabled.isChecked = latestSettings.riskAreaAlertEnabled
            suppressRiskAreaChange = false
            updateRiskHexToolbarUi()
            binding.spRiskHexPickerMapView.setRiskTheme(true)
            binding.spRiskHexPickerMapView.setState(
                selectedRiskHexGridMode,
                selectedRiskHexKeys,
                selectedRiskHexBrush,
                selectedRiskHexPaintAdd
            )
        }
        updateClickerToggleButton()
        updatePermissionStatus()
        attachOcrStateListener()
        updateOcrToggleButtonLabel()
        updateFloatingBarButtonLabel()
        updateClickerStepsSummary(latestSettings.clickerSteps)
        updateRadarStatusLabel()
        updateRodizioStatusLabel(latestSettings)
        KeepAliveAutomationService.sync(applicationContext)
        refreshHistoryAndHeatmap()
        maybeShowRadarUpdateReminderDialog()
    }

    override fun onPause() {
        binding.hexHeatmapView.onPause()
        binding.spHexPickerMapView.onPause()
        binding.spRiskHexPickerMapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        KeepAliveAutomationService.sync(applicationContext)
        super.onStop()
    }

    private fun setupInteractiveControls() {
        // Base de avaliação (Valor Bruto vs Lucro Líquido)
        binding.btnEvalGross.setOnClickListener {
            selectedEvaluateOn = "gross"
            updateEvalModeButtons()
        }
        binding.btnEvalNet.setOnClickListener {
            selectedEvaluateOn = "net"
            updateEvalModeButtons()
        }

        // Tipo de veículo (Combustão | Híbrido | Elétrico)
        binding.btnVehicleCombustion.setOnClickListener { switchVehicleType(DriverSettings.VEHICLE_COMBUSTION) }
        binding.btnVehicleHybrid.setOnClickListener { switchVehicleType(DriverSettings.VEHICLE_HYBRID) }
        binding.btnVehicleElectric.setOnClickListener { switchVehicleType(DriverSettings.VEHICLE_ELECTRIC) }

        // Comparações do Dia (Hoje | Ontem | 7 dias | Tudo)
        binding.btnKpiPeriodToday.setOnClickListener { selectKpiPeriod("TODAY") }
        binding.btnKpiPeriodYesterday.setOnClickListener { selectKpiPeriod("YESTERDAY") }
        binding.btnKpiPeriod7d.setOnClickListener { selectKpiPeriod("7D") }
        binding.btnKpiPeriodAll.setOnClickListener { selectKpiPeriod("ALL") }
        binding.btnOpenAllDaysComparison.setOnClickListener { showAllDaysComparisonDialog() }
        binding.btnShowAllHoursDialog.setOnClickListener { showAllHoursOfDayDialog() }

        // Salva imediatamente ao marcar/desmarcar apps de leitura ou voz (sem depender do botão Salvar)
        val autoSaveReadPrefs = android.widget.CompoundButton.OnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
                updatePermissionStatus()
            }
        }
        binding.cbReadUber.setOnCheckedChangeListener(autoSaveReadPrefs)
        binding.cbRead99.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
                updateOcrToggleButtonLabel()
                updatePermissionStatus()
            }
        }
        binding.cbReadInDrive.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
                updateOcrToggleButtonLabel()
                updatePermissionStatus()
            }
        }
        binding.btnInlineToggleOcrCapture.setOnClickListener {
            handleToggleOcrCaptureClick()
        }
        binding.btnTopOcrBannerActivate.setOnClickListener {
            handleToggleOcrCaptureClick()
        }
        attachOcrStateListener()
        updateOcrToggleButtonLabel()
        binding.switchVoiceReadEnabled.setOnCheckedChangeListener(autoSaveReadPrefs)
        binding.btnVoiceFemale.setOnClickListener {
            selectedVoiceGender = "female"
            selectedVoiceName = ""
            syncTtsVoiceSpinnerSelection()
            updateVoiceGenderButtons()
            if (!suppressAutoAcceptDialog) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        binding.btnVoiceMale.setOnClickListener {
            selectedVoiceGender = "male"
            selectedVoiceName = ""
            syncTtsVoiceSpinnerSelection()
            updateVoiceGenderButtons()
            if (!suppressAutoAcceptDialog) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        binding.spinnerVoiceStyle.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAutoAcceptDialog || suppressVoicePickerEvents) return
                val styleKey = RideVoiceSpeaker.VOICE_STYLES.getOrNull(position)?.first ?: "padrao"
                if (styleKey == selectedVoiceStyle) return
                selectedVoiceStyle = styleKey
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        binding.spinnerTtsVoice.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAutoAcceptDialog || suppressVoicePickerEvents) return
                val chosenName = if (position <= 0) "" else installedVoiceOptions.getOrNull(position - 1)?.voiceName.orEmpty()
                if (chosenName == selectedVoiceName) return
                selectedVoiceName = chosenName
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        binding.seekVoicePitch.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (70 + progress).coerceIn(70, 130)
                selectedVoicePitchPct = pct
                updateVoicePitchLabel(pct)
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                if (!suppressAutoAcceptDialog && !suppressVoicePickerEvents) {
                    RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
                }
            }
        })
        binding.btnDownloadVoices.setOnClickListener {
            openAndroidTtsVoiceInstall()
        }
        binding.btnTestVoiceSample.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            voiceSpeaker?.speakRideVerdict(
                fareBRL = 37.90,
                verdict = RideVerdict.GREEN,
                appName = "99",
                bypassCooldown = true
            )
        }
        binding.spinnerPopupPosition.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAutoAcceptDialog || position == lastSavedPopupPosIdx) return
                lastSavedPopupPosIdx = position
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
                val posLabel = when (position) {
                    1 -> "Centro"
                    2 -> "Lado direito"
                    else -> "Lado esquerdo"
                }
                Toast.makeText(this@MainActivity, "Posição do pop-up: $posLabel", Toast.LENGTH_SHORT).show()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        binding.spinnerPopupNightMode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAutoAcceptDialog || position == lastSavedNightModeIdx) return
                lastSavedNightModeIdx = position
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
                val modeLabel = when (position) {
                    1 -> "Sempre noite (suave)"
                    2 -> "Sempre dia (vibrante)"
                    else -> "Automático (18h às 6h)"
                }
                Toast.makeText(this@MainActivity, "Modo noite do pop-up: $modeLabel", Toast.LENGTH_SHORT).show()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }

        // Modo Volta pra Casa
        binding.switchGoingHomeEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressGoingHomeChange) return@setOnCheckedChangeListener
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            KeepAliveAutomationService.sync(applicationContext)
            if (isChecked && updated.goingHomeAddress.isNotBlank() && !RideStorage.hasValidGoingHomeCoords(updated)) {
                geocodeGoingHomeAddressAsync(updated.goingHomeAddress)
            }
            updateGoingHomeStatusLabel(updated)
            Toast.makeText(
                this,
                if (isChecked) "Modo Volta pra Casa ativado" else "Modo Volta pra Casa desativado",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.cbGoingHomeVoice.setOnCheckedChangeListener { _, _ ->
            if (suppressGoingHomeChange) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }
        binding.cbGoingHomeAutoAccept.setOnCheckedChangeListener { _, _ ->
            if (suppressGoingHomeChange) return@setOnCheckedChangeListener
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            KeepAliveAutomationService.sync(applicationContext)
        }
        binding.btnUseCurrentAsHome.setOnClickListener {
            if (!RadarMonitorController.hasLocationPermission(this)) {
                Toast.makeText(this, "Libere a Localização (GPS) para salvar sua casa", Toast.LENGTH_LONG).show()
                requestPermissionsLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
                return@setOnClickListener
            }
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val loc = try {
                listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                    .mapNotNull { p -> try { lm?.getLastKnownLocation(p) } catch (_: SecurityException) { null } }
                    .maxByOrNull { it.time }
            } catch (_: Exception) {
                null
            }
            if (loc == null) {
                Toast.makeText(this, "Sem sinal de GPS no momento. Digite o endereço.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            cachedGoingHomeLat = loc.latitude
            cachedGoingHomeLng = loc.longitude
            val fallbackLabel = String.format(Locale.US, "GPS salvo (%.4f, %.4f)", loc.latitude, loc.longitude)
            binding.etGoingHomeAddress.setText(fallbackLabel)
            val saved = collectSettingsFromUi().copy(
                goingHomeLat = loc.latitude,
                goingHomeLng = loc.longitude
            )
            RideStorage.saveSettings(this, saved)
            updateGoingHomeStatusLabel(saved)
            bgUiExecutor.execute {
                val addrLabel = try {
                    @Suppress("DEPRECATION")
                    val hits = Geocoder(applicationContext, Locale("pt", "BR")).getFromLocation(loc.latitude, loc.longitude, 1)
                    val a = hits?.firstOrNull()
                    val line = a?.getAddressLine(0)?.trim().orEmpty()
                    if (line.isNotEmpty()) line else fallbackLabel
                } catch (_: Throwable) {
                    fallbackLabel
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (addrLabel != fallbackLabel) {
                        binding.etGoingHomeAddress.setText(addrLabel)
                        val refreshed = collectSettingsFromUi().copy(
                            goingHomeAddress = addrLabel,
                            goingHomeLat = loc.latitude,
                            goingHomeLng = loc.longitude
                        )
                        RideStorage.saveSettings(this, refreshed)
                        updateGoingHomeStatusLabel(refreshed)
                    }
                    Toast.makeText(this, "Endereço de casa salvo pelo GPS!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Controles do Alerta Extra de Radares Fixos (GPS)
        FixedRadarManager.setStatusListener {
            runOnUiThread { updateRadarStatusLabel() }
        }
        binding.switchRadarAlertEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressRadarChange) return@setOnCheckedChangeListener
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            if (isChecked && !RadarMonitorController.hasLocationPermission(this)) {
                Toast.makeText(this, "Libere a Localização (GPS) para ativar o alerta de radares", Toast.LENGTH_LONG).show()
                requestPermissionsLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            } else {
                RadarMonitorController.syncState(applicationContext)
                TabletSplitAccessibilityService.syncRadarState()
                KeepAliveAutomationService.sync(applicationContext)
                if (isChecked) {
                    triggerRegionalRadarSync(force = false)
                }
            }
            updateRadarStatusLabel()
            updatePermissionStatus()
        }
        binding.switchSpeedometerEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressRadarChange) return@setOnCheckedChangeListener
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            if (isChecked && !RadarMonitorController.hasLocationPermission(this)) {
                Toast.makeText(this, "Libere a Localização (GPS) para ativar o velocímetro", Toast.LENGTH_LONG).show()
                requestPermissionsLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            } else {
                RadarMonitorController.syncState(applicationContext)
                TabletSplitAccessibilityService.syncRadarState()
                KeepAliveAutomationService.sync(applicationContext)
            }
            updatePermissionStatus()
        }
        val autoSaveRadarPref = android.widget.CompoundButton.OnCheckedChangeListener { _, _ ->
            if (!suppressRadarChange) {
                RideStorage.saveSettings(this, collectSettingsFromUi())
                RadarMonitorController.syncState(applicationContext)
                TabletSplitAccessibilityService.syncRadarState()
            }
        }
        binding.cbRadarPopupEnabled.setOnCheckedChangeListener(autoSaveRadarPref)
        binding.cbRadarVoiceEnabled.setOnCheckedChangeListener(autoSaveRadarPref)
        binding.cbRadarOnlyAboveLimit.setOnCheckedChangeListener(autoSaveRadarPref)
        binding.cbRadarOverLimitBeep.setOnCheckedChangeListener(autoSaveRadarPref)
        binding.cbRadarUpdateReminder.setOnCheckedChangeListener(autoSaveRadarPref)
        binding.spinnerRadarDistance.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressRadarChange || position == lastSavedRadarDistIdx) return
                lastSavedRadarDistIdx = position
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        binding.btnRadarSyncNow.setOnClickListener {
            if (!RadarMonitorController.hasLocationPermission(this)) {
                requestPermissionsLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
                return@setOnClickListener
            }
            triggerRegionalRadarSync(force = true)
        }
        binding.btnRadarMarkHere.setOnClickListener {
            promptAddManualRadarHere()
        }
        binding.btnRadarTestBadge.setOnClickListener {
            val s = collectSettingsFromUi()
            RideStorage.saveSettings(this, s)
            RadarMonitorController.triggerSampleAlert(this, voiceSpeaker)
        }
        binding.btnRadarRestoreIgnored.setOnClickListener {
            val restored = FixedRadarManager.restoreIgnoredRadars(this)
            updateRadarStatusLabel()
            if (restored > 0) {
                Toast.makeText(this, "$restored radar(es) restaurado(s) na base.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Nenhum radar negado para restaurar.", Toast.LENGTH_SHORT).show()
            }
        }
        binding.switchRodizioAlertEnabled.setOnCheckedChangeListener { _, _ ->
            if (!suppressRodizioChange) {
                val updated = collectSettingsFromUi()
                RideStorage.saveSettings(this, updated)
                updateRodizioStatusLabel(updated)
            }
        }
        binding.spinnerRodizioPlateDigit.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressRodizioChange) return
                val updated = collectSettingsFromUi()
                RideStorage.saveSettings(this@MainActivity, updated)
                updateRodizioStatusLabel(updated)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        binding.spinnerRodizioVoiceInterval.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressRodizioChange) return
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }

        // Toggle Clicador Ativado/Desativado
        binding.btnToggleClicker.setOnClickListener {
            selectedClickerEnabled = !selectedClickerEnabled
            updateClickerToggleButton()
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            TabletSplitAccessibilityService.syncClickerState()
            KeepAliveAutomationService.sync(applicationContext)
        }

        // Zona / App alvo do clicador
        binding.btnTargetUber.setOnClickListener {
            selectedClickerTargetPkg = DriverSettings.PACKAGE_UBER
            updateClickerTargetButtons()
            RideStorage.saveSettings(this, collectSettingsFromUi())
            TabletSplitAccessibilityService.syncClickerState()
        }
        binding.btnTarget99.setOnClickListener {
            selectedClickerTargetPkg = DriverSettings.PACKAGE_99
            updateClickerTargetButtons()
            RideStorage.saveSettings(this, collectSettingsFromUi())
            TabletSplitAccessibilityService.syncClickerState()
        }
        binding.btnTargetInDrive.setOnClickListener {
            selectedClickerTargetPkg = DriverSettings.PACKAGE_INDRIVE
            updateClickerTargetButtons()
            RideStorage.saveSettings(this, collectSettingsFromUi())
            TabletSplitAccessibilityService.syncClickerState()
        }

        // Modo de gesto do clicador
        binding.btnModeTap.setOnClickListener {
            selectedClickerMode = ClickerMode.TAP
            updateClickerModeButtons()
        }
        binding.btnModeSwipe.setOnClickListener {
            selectedClickerMode = ClickerMode.SWIPE_DOWN
            updateClickerModeButtons()
        }
        binding.btnModeAlternate.setOnClickListener {
            selectedClickerMode = ClickerMode.ALTERNATE
            updateClickerModeButtons()
        }

        // Sliders de intervalo (1..20s) e pausa (5..30s)
        binding.seekIntervalSec.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedIntervalSec = (progress + 1).coerceIn(1, 20)
                binding.tvIntervalSecValue.text = "${selectedIntervalSec}s"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekPauseSec.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedPauseSec = (progress + 5).coerceIn(5, 30)
                binding.tvPauseSecValue.text = "${selectedPauseSec}s"
                binding.tvClickerSubtitle.text = "Pausa automática de ${selectedPauseSec}s sempre que uma corrida aparecer."
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Filtros do Histórico
        binding.btnFilterAppAll.setOnClickListener { setHistoryAppFilter("ALL") }
        binding.btnFilterAppUber.setOnClickListener { setHistoryAppFilter("Uber") }
        binding.btnFilterApp99.setOnClickListener { setHistoryAppFilter("99") }
        binding.btnFilterAppInDrive.setOnClickListener { setHistoryAppFilter("InDrive") }

        binding.btnFilterDecAll.setOnClickListener { setHistoryDecisionFilter("ALL") }
        binding.btnFilterDecAccepted.setOnClickListener { setHistoryDecisionFilter("ACCEPTED") }
        binding.btnFilterDecRejected.setOnClickListener { setHistoryDecisionFilter("REJECTED") }

        binding.btnFilterTagAll.setOnClickListener { setHistoryTagFilter("ALL") }
        binding.btnFilterTagCash.setOnClickListener { setHistoryTagFilter("CASH") }
        binding.btnFilterTagStop.setOnClickListener { setHistoryTagFilter("STOP") }
        binding.btnFilterTagOutSp.setOnClickListener { setHistoryTagFilter("OUT_SP") }

        binding.btnFilterPeriodAll.setOnClickListener { setHistoryPeriodFilter("ALL") }
        binding.btnFilterPeriodToday.setOnClickListener { setHistoryPeriodFilter("TODAY") }
        binding.btnFilterPeriodYesterday.setOnClickListener { setHistoryPeriodFilter("YESTERDAY") }
        binding.btnFilterPeriodWeek.setOnClickListener { setHistoryPeriodFilter("WEEK") }
        binding.btnFilterPeriodMonth.setOnClickListener { setHistoryPeriodFilter("MONTH") }
        binding.btnFilterPickCalendarDay.setOnClickListener { showHistoryCalendarPicker() }
        binding.btnFilterClearCalendarDay.setOnClickListener { setHistoryPeriodFilter("ALL") }

        // Barra Flutuante Multi-Ponto (estilo foto)
        binding.btnToggleFloatingBar.setOnClickListener {
            if (!isAccessibilityEnabled() || !TabletSplitAccessibilityService.isServiceRunning) {
                Toast.makeText(
                    this,
                    "Ative o Click Certo na Acessibilidade para abrir a barra flutuante",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Libere a permissão Sobrepor Tela primeiro", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            TabletSplitAccessibilityService.toggleFloatingBar()
            binding.root.postDelayed({ updateFloatingBarButtonLabel() }, 180L)
        }

        binding.btnPresetSwipeStep.setOnClickListener {
            val cur = collectSettingsFromUi()
            val defaults = defaultClickerSteps()
            RideStorage.saveSettings(this, cur.copy(clickerSteps = defaults))
            TabletSplitAccessibilityService.reloadClickerSteps()
            updateClickerStepsSummary(defaults)
            Toast.makeText(this, "Arraste 1 restaurado (igual à foto)", Toast.LENGTH_SHORT).show()
        }

        binding.btnAddQuickTapStep.setOnClickListener {
            val cur = collectSettingsFromUi()
            val nextSteps = cur.clickerSteps.toMutableList()
            val offset = (nextSteps.size % 5) * 0.05f
            nextSteps.add(
                ClickerStep(
                    id = nextSteps.size + 1,
                    type = ClickerStepType.TAP,
                    startXRatio = (0.50f + offset).coerceIn(0.10f, 0.85f),
                    startYRatio = (0.50f + offset).coerceIn(0.15f, 0.85f),
                    delayMs = cur.clickerStepDelayMs,
                    durationMs = cur.clickerTapDurationMs
                )
            )
            RideStorage.saveSettings(this, cur.copy(clickerSteps = nextSteps))
            TabletSplitAccessibilityService.reloadClickerSteps()
            updateClickerStepsSummary(nextSteps)
            Toast.makeText(this, "Clique ${nextSteps.size} adicionado", Toast.LENGTH_SHORT).show()
        }

        binding.btnStopInfinite.setOnClickListener {
            selectedStopMode = "infinite"
            updateStopModeButtons()
        }
        binding.btnStopCycles.setOnClickListener {
            selectedStopMode = "cycles"
            updateStopModeButtons()
        }

        binding.btnStopDisableClicker.setOnClickListener {
            selectedClickerEnabled = false
            updateClickerToggleButton()
            val updated = collectSettingsFromUi().copy(
                clickerEnabled = false,
                floatingBarKeepOpen = false,
                floatingBarKeepPlaying = false
            )
            RideStorage.saveSettings(this, updated)
            TabletSplitAccessibilityService.stopAndDisableClickerCompletely()
            TabletSplitAccessibilityService.syncClickerState()
            KeepAliveAutomationService.sync(applicationContext)
            updateFloatingBarButtonLabel()
            Toast.makeText(this, "Clicador pausado e desativado completamente", Toast.LENGTH_SHORT).show()
        }

        binding.btnBankModeDisableAccess.setOnClickListener {
            performBankModeDisableAccessibility()
        }

        binding.btnOpenDiagLogsFromClicker.setOnClickListener {
            showDiagLogsDialog()
        }
    }

    private fun updateStopModeButtons() {
        styleSegmented(binding.btnStopInfinite, selectedStopMode != "cycles")
        styleSegmented(binding.btnStopCycles, selectedStopMode == "cycles")
        binding.etMaxCycles.isEnabled = selectedStopMode == "cycles"
        binding.etMaxCycles.alpha = if (selectedStopMode == "cycles") 1f else 0.45f
    }

    private fun updateFloatingBarButtonLabel() {
        val visible = TabletSplitAccessibilityService.isFloatingBarVisible()
        binding.btnToggleFloatingBar.text = if (visible) {
            "Fechar Barra Flutuante"
        } else {
            "Abrir Barra Flutuante na Tela"
        }
        binding.btnToggleFloatingBar.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (visible) "#E11D48" else "#059669")
        )
    }

    private fun updateClickerStepsSummary(steps: List<ClickerStep>) {
        val swipes = steps.count { it.type == ClickerStepType.SWIPE }
        val taps = steps.count { it.type == ClickerStepType.TAP }
        val desc = buildList {
            if (swipes > 0) add("$swipes arraste${if (swipes == 1) "" else "s"}")
            if (taps > 0) add("$taps clique${if (taps == 1) "" else "s"}")
        }.joinToString(" + ").ifEmpty { "nenhum alvo" }
        binding.tvClickerStepsSummary.text = "${steps.size} passo${if (steps.size == 1) "" else "s"} ($desc) · Pausa automática ao tocar corrida"
    }

    private fun setHistoryAppFilter(app: String) {
        historyAppFilter = app
        updateHistoryFilterButtons()
        renderHistoryCards(cachedCards)
    }

    private fun setHistoryDecisionFilter(dec: String) {
        historyDecisionFilter = dec
        updateHistoryFilterButtons()
        renderHistoryCards(cachedCards)
    }

    private fun setHistoryTagFilter(tag: String) {
        historyTagFilter = tag
        updateHistoryFilterButtons()
        renderHistoryCards(cachedCards)
    }

    private fun setHistoryPeriodFilter(period: String) {
        historyPeriodFilter = period
        if (period != "CUSTOM_DAY") {
            historyCustomDayKey = null
        }
        updateHistoryFilterButtons()
        renderHistoryCards(cachedCards)
    }

    private fun showHistoryCalendarPicker() {
        val cal = Calendar.getInstance()
        val existingKey = historyCustomDayKey
        if (!existingKey.isNullOrBlank()) {
            val parts = existingKey.split("-")
            if (parts.size == 3) {
                val y = parts[0].toIntOrNull()
                val m = parts[1].toIntOrNull()
                val d = parts[2].toIntOrNull()
                if (y != null && m != null && d != null) {
                    cal.set(y, (m - 1).coerceIn(0, 11), d.coerceIn(1, 31))
                }
            }
        }
        val dialog = DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                historyCustomDayKey = String.format(
                    Locale.US,
                    "%04d-%02d-%02d",
                    year,
                    month + 1,
                    dayOfMonth
                )
                historyPeriodFilter = "CUSTOM_DAY"
                updateHistoryFilterButtons()
                renderHistoryCards(cachedCards)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        )
        dialog.datePicker.maxDate = System.currentTimeMillis()
        dialog.show()
    }

    private fun describeActiveHistoryPeriod(nowMs: Long = System.currentTimeMillis()): String {
        val customKey = historyCustomDayKey
        if (historyPeriodFilter == "CUSTOM_DAY" && !customKey.isNullOrBlank()) {
            return RideStorage.formatDayLabel(customKey, nowMs)
        }
        return when (historyPeriodFilter) {
            "TODAY" -> "Hoje"
            "YESTERDAY" -> "Ontem"
            "WEEK" -> "Semana (7 dias)"
            "MONTH" -> "Mês (30 dias)"
            else -> "Tudo"
        }
    }

    private fun styleSegmented(view: TextView, active: Boolean) {
        if (active) {
            view.setBackgroundResource(R.drawable.bg_segmented_active)
            view.setTextColor(Color.WHITE)
        } else {
            view.background = null
            view.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun styleChoiceChip(view: TextView, active: Boolean) {
        if (active) {
            view.setBackgroundResource(R.drawable.bg_chip_selected)
            view.setTextColor(Color.parseColor("#6EE7B7"))
        } else {
            view.setBackgroundResource(R.drawable.bg_chip_unselected)
            view.setTextColor(Color.parseColor("#94A3B8"))
        }
    }

    private fun updateEvalModeButtons() {
        styleSegmented(binding.btnEvalGross, selectedEvaluateOn != "net")
        styleSegmented(binding.btnEvalNet, selectedEvaluateOn == "net")
    }

    private fun updateVoiceGenderButtons() {
        styleSegmented(binding.btnVoiceFemale, selectedVoiceGender != "male")
        styleSegmented(binding.btnVoiceMale, selectedVoiceGender == "male")
    }

    private fun updateVoicePitchLabel(pct: Int) {
        val desc = when {
            pct <= 82 -> "Bem grave"
            pct <= 94 -> "Mais grave"
            pct <= 106 -> "Normal"
            pct <= 118 -> "Mais aguda"
            else -> "Bem aguda"
        }
        binding.tvVoicePitchValue.text = "$pct% · $desc"
    }

    private fun populateTtsVoiceSpinner(options: List<RideVoiceSpeaker.TtsVoiceOption>) {
        installedVoiceOptions = options
        val labels = mutableListOf("Automática (pelo botão acima)")
        options.forEach { labels.add(it.label) }
        suppressVoicePickerEvents = true
        binding.spinnerTtsVoice.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        syncTtsVoiceSpinnerSelection()
        suppressVoicePickerEvents = false

        binding.tvVoiceAvailableHint.text = when {
            options.isEmpty() -> "Nenhuma voz em português listada pelo aparelho."
            options.size == 1 -> "1 voz instalada. Toque em Baixar vozes para ter mais opções."
            else -> "${options.size} vozes em português encontradas — teste cada uma!"
        }
    }

    private fun syncTtsVoiceSpinnerSelection() {
        val idx = if (selectedVoiceName.isBlank()) {
            0
        } else {
            val found = installedVoiceOptions.indexOfFirst { it.voiceName == selectedVoiceName }
            if (found >= 0) found + 1 else 0
        }
        val prev = suppressVoicePickerEvents
        suppressVoicePickerEvents = true
        if (binding.spinnerTtsVoice.adapter != null && idx < binding.spinnerTtsVoice.adapter.count) {
            binding.spinnerTtsVoice.setSelection(idx, false)
        }
        suppressVoicePickerEvents = prev
    }

    private fun openAndroidTtsVoiceInstall() {
        val attempts = listOf(
            Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
            Intent("com.android.settings.TTS_SETTINGS")
        )
        for (intent in attempts) {
            try {
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Baixe vozes em Português (Brasil) e depois volte ao app para escolher.",
                    Toast.LENGTH_LONG
                ).show()
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(
            this,
            "Abra Configurações → Idioma e entrada → Conversão de texto em voz.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun updateClickerToggleButton() {
        if (selectedClickerEnabled) {
            binding.btnToggleClicker.text = "Ativado"
            binding.btnToggleClicker.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
            binding.btnToggleClicker.setTextColor(Color.WHITE)
        } else {
            binding.btnToggleClicker.text = "Desativado"
            binding.btnToggleClicker.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            binding.btnToggleClicker.setTextColor(Color.parseColor("#E2E8F0"))
        }
    }

    private fun updateClickerTargetButtons() {
        styleChoiceChip(binding.btnTargetUber, selectedClickerTargetPkg == DriverSettings.PACKAGE_UBER)
        styleChoiceChip(binding.btnTarget99, DriverSettings.is99Package(selectedClickerTargetPkg))
        styleChoiceChip(binding.btnTargetInDrive, selectedClickerTargetPkg == DriverSettings.PACKAGE_INDRIVE)
    }

    private fun updateClickerModeButtons() {
        styleChoiceChip(binding.btnModeTap, selectedClickerMode == ClickerMode.TAP)
        styleChoiceChip(binding.btnModeSwipe, selectedClickerMode == ClickerMode.SWIPE_DOWN)
        styleChoiceChip(binding.btnModeAlternate, selectedClickerMode == ClickerMode.ALTERNATE)
    }

    private fun updateHistoryFilterButtons() {
        styleSegmented(binding.btnFilterAppAll, historyAppFilter == "ALL")
        styleSegmented(binding.btnFilterAppUber, historyAppFilter == "Uber")
        styleSegmented(binding.btnFilterApp99, historyAppFilter == "99")
        styleSegmented(binding.btnFilterAppInDrive, historyAppFilter == "InDrive")

        styleSegmented(binding.btnFilterDecAll, historyDecisionFilter == "ALL")
        styleSegmented(binding.btnFilterDecAccepted, historyDecisionFilter == "ACCEPTED")
        styleSegmented(binding.btnFilterDecRejected, historyDecisionFilter == "REJECTED")

        styleSegmented(binding.btnFilterTagAll, historyTagFilter == "ALL")
        styleSegmented(binding.btnFilterTagCash, historyTagFilter == "CASH")
        styleSegmented(binding.btnFilterTagStop, historyTagFilter == "STOP")
        styleSegmented(binding.btnFilterTagOutSp, historyTagFilter == "OUT_SP")

        val customKey = historyCustomDayKey
        val isCustomDay = historyPeriodFilter == "CUSTOM_DAY" && !customKey.isNullOrBlank()
        styleSegmented(binding.btnFilterPeriodAll, !isCustomDay && historyPeriodFilter == "ALL")
        styleSegmented(binding.btnFilterPeriodToday, !isCustomDay && historyPeriodFilter == "TODAY")
        styleSegmented(binding.btnFilterPeriodYesterday, !isCustomDay && historyPeriodFilter == "YESTERDAY")
        styleSegmented(binding.btnFilterPeriodWeek, !isCustomDay && historyPeriodFilter == "WEEK")
        styleSegmented(binding.btnFilterPeriodMonth, !isCustomDay && historyPeriodFilter == "MONTH")

        if (isCustomDay && customKey != null) {
            val parts = customKey.split("-")
            val brDate = if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else customKey
            binding.btnFilterPickCalendarDay.text = "📅 Dia: $brDate (Trocar)"
            binding.btnFilterPickCalendarDay.setTextColor(Color.parseColor("#38BDF8"))
            binding.btnFilterClearCalendarDay.visibility = View.VISIBLE
        } else {
            binding.btnFilterPickCalendarDay.text = "📅 Escolher dia no calendário"
            binding.btnFilterPickCalendarDay.setTextColor(Color.parseColor("#E2E8F0"))
            binding.btnFilterClearCalendarDay.visibility = View.GONE
        }
    }

    private fun showAboutDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_about_click_certo, null)
        val ivLogo = view.findViewById<ImageView>(R.id.ivAboutLogo)
        ivLogo.setOnClickListener {
            showLargeLogoDialog()
        }

        AlertDialog.Builder(this)
            .setTitle("Sobre o CLICK CERTO")
            .setView(view)
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun showLargeLogoDialog() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_logo_zoom)
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
        dialog.findViewById<View>(R.id.zoomRoot).setOnClickListener {
            dialog.dismiss()
        }
        dialog.findViewById<View>(R.id.tvCloseLargeLogo).setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun parseBrazilianNumber(raw: String, fallback: Double): Double {
        val cleaned = raw.trim().replace("R$", "", ignoreCase = true).replace(" ", "")
        if (cleaned.isEmpty()) return fallback
        val normalized = when {
            cleaned.contains(".") && cleaned.contains(",") ->
                cleaned.replace(".", "").replace(",", ".")
            cleaned.contains(",") ->
                cleaned.replace(",", ".")
            else -> cleaned
        }
        return normalized.toDoubleOrNull() ?: fallback
    }

    private fun showGoalWizardDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_goal_wizard, null)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvStepLabel = view.findViewById<TextView>(R.id.tvWizardStepLabel)
        val btnClose = view.findViewById<Button>(R.id.btnWizardClose)
        val bar1 = view.findViewById<View>(R.id.viewStepBar1)
        val bar2 = view.findViewById<View>(R.id.viewStepBar2)
        val bar3 = view.findViewById<View>(R.id.viewStepBar3)

        val step1 = view.findViewById<View>(R.id.layoutWizardStep1)
        val step2 = view.findViewById<View>(R.id.layoutWizardStep2)
        val step3 = view.findViewById<View>(R.id.layoutWizardStep3)

        val etWeeklyGoal = view.findViewById<EditText>(R.id.etWizardWeeklyGoal)
        val etHoursDay = view.findViewById<EditText>(R.id.etWizardHoursPerDay)
        val etKmDay = view.findViewById<EditText>(R.id.etWizardKmPerDay)
        val tvEstimateKm = view.findViewById<TextView>(R.id.tvWizardEstimateKm)

        val tvSubtitle = view.findViewById<TextView>(R.id.tvWizardSuggestionSubtitle)
        val tvGreenKm = view.findViewById<TextView>(R.id.tvSuggestGreenKm)
        val tvRedKm = view.findViewById<TextView>(R.id.tvSuggestRedKm)
        val tvGreenHour = view.findViewById<TextView>(R.id.tvSuggestGreenHour)
        val tvRedHour = view.findViewById<TextView>(R.id.tvSuggestRedHour)
        val tvSummaryGood = view.findViewById<TextView>(R.id.tvSuggestSummaryGood)
        val tvSummaryBad = view.findViewById<TextView>(R.id.tvSuggestSummaryBad)
        val tvSummaryMeta = view.findViewById<TextView>(R.id.tvSuggestSummaryMeta)

        val btnBack = view.findViewById<Button>(R.id.btnWizardBack)
        val btnNext = view.findViewById<Button>(R.id.btnWizardNext)

        val dayButtons = listOf(
            view.findViewById<Button>(R.id.btnDay1),
            view.findViewById<Button>(R.id.btnDay2),
            view.findViewById<Button>(R.id.btnDay3),
            view.findViewById<Button>(R.id.btnDay4),
            view.findViewById<Button>(R.id.btnDay5),
            view.findViewById<Button>(R.id.btnDay6),
            view.findViewById<Button>(R.id.btnDay7)
        )

        var currentStep = 1
        var selectedDays = 6
        var lastSuggested: RideCalculator.SuggestedGoals? = null
        val ptBr = Locale("pt", "BR")

        fun updateDayButtons() {
            val activeBg = ColorStateList.valueOf(Color.parseColor("#059669"))
            val inactiveBg = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            val activeText = Color.parseColor("#FFFFFF")
            val inactiveText = Color.parseColor("#CBD5E1")
            dayButtons.forEachIndexed { index, button ->
                val isSelected = (index + 1) == selectedDays
                button.backgroundTintList = if (isSelected) activeBg else inactiveBg
                button.setTextColor(if (isSelected) activeText else inactiveText)
            }
        }

        fun updateSuggestionPreview() {
            val weeklyGoal = parseBrazilianNumber(etWeeklyGoal.text.toString(), 3000.0).coerceAtLeast(100.0)
            val hoursDay = parseBrazilianNumber(etHoursDay.text.toString(), 12.0).coerceIn(1.0, 20.0)
            val kmDay = parseBrazilianNumber(etKmDay.text.toString(), 250.0).coerceIn(10.0, 800.0)

            val suggested = RideCalculator.suggestGoals(weeklyGoal, selectedDays, hoursDay, kmDay)
            lastSuggested = suggested

            val goalStr = String.format(ptBr, "R$ %,.0f", suggested.weeklyGoalBRL)
            val greenKmStr = String.format(ptBr, "R$ %.2f", suggested.greenPerKm)
            val redKmStr = String.format(ptBr, "R$ %.2f", suggested.redPerKm)
            val greenHrStr = String.format(ptBr, "R$ %.0f", suggested.greenPerHour)
            val redHrStr = String.format(ptBr, "R$ %.0f", suggested.redPerHour)
            val monthlyEst = String.format(ptBr, "R$ %,.0f", suggested.weeklyGoalBRL * 4.33)
            val weekKmStr = String.format(ptBr, "%,.0f", suggested.weeklyKm)
            val weekHrStr = String.format(ptBr, "%.0f", suggested.weeklyHours)

            tvSubtitle.text = "Para bater a meta de $goalStr por semana, priorize corridas a partir de:"
            tvGreenKm.text = "$greenKmStr /km"
            tvRedKm.text = "Ruim abaixo de $redKmStr/km"
            tvGreenHour.text = "$greenHrStr /hr"
            tvRedHour.text = "Ruim abaixo de $redHrStr/hr"
            tvSummaryGood.text = "● Boas acima de $greenKmStr/km · $greenHrStr/hr"
            tvSummaryBad.text = "● Ruins abaixo de $redKmStr/km · $redHrStr/hr"
            tvSummaryMeta.text = "Base: $weekHrStr h/sem · $weekKmStr km/sem · ~$monthlyEst/mês"
        }

        fun renderStep() {
            step1.visibility = if (currentStep == 1) View.VISIBLE else View.GONE
            step2.visibility = if (currentStep == 2) View.VISIBLE else View.GONE
            step3.visibility = if (currentStep == 3) View.VISIBLE else View.GONE

            tvStepLabel.text = "Passo $currentStep de 3"
            val activeBar = Color.parseColor("#059669")
            val inactiveBar = Color.parseColor("#334155")
            bar1.setBackgroundColor(if (currentStep >= 1) activeBar else inactiveBar)
            bar2.setBackgroundColor(if (currentStep >= 2) activeBar else inactiveBar)
            bar3.setBackgroundColor(if (currentStep >= 3) activeBar else inactiveBar)

            btnBack.visibility = if (currentStep > 1) View.VISIBLE else View.GONE
            if (currentStep == 3) {
                updateSuggestionPreview()
                btnNext.text = "Aplicar filtros"
                btnNext.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
            } else {
                btnNext.text = "Continuar"
                btnNext.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
            }
        }

        view.findViewById<Button>(R.id.btnPreset1500).setOnClickListener { etWeeklyGoal.setText("1500") }
        view.findViewById<Button>(R.id.btnPreset2000).setOnClickListener { etWeeklyGoal.setText("2000") }
        view.findViewById<Button>(R.id.btnPreset3000).setOnClickListener { etWeeklyGoal.setText("3000") }
        view.findViewById<Button>(R.id.btnPreset4000).setOnClickListener { etWeeklyGoal.setText("4000") }

        dayButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                selectedDays = index + 1
                updateDayButtons()
            }
        }

        tvEstimateKm.setOnClickListener {
            val hours = parseBrazilianNumber(etHoursDay.text.toString(), 12.0).coerceIn(1.0, 20.0)
            val estimatedKm = Math.round(hours * 21.0 / 10.0) * 10
            etKmDay.setText(estimatedKm.toString())
            Toast.makeText(
                this,
                "Estimativa urbana: ~${estimatedKm} km/dia (${hours.toInt()}h × ~21 km/h)",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnClose.setOnClickListener { dialog.dismiss() }

        btnBack.setOnClickListener {
            if (currentStep > 1) {
                currentStep -= 1
                renderStep()
            }
        }

        btnNext.setOnClickListener {
            when (currentStep) {
                1 -> {
                    val goal = parseBrazilianNumber(etWeeklyGoal.text.toString(), 0.0)
                    if (goal < 100.0) {
                        Toast.makeText(this, "Informe uma meta semanal válida (ex: 3000)", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    currentStep = 2
                    renderStep()
                }
                2 -> {
                    val hours = parseBrazilianNumber(etHoursDay.text.toString(), 0.0)
                    val km = parseBrazilianNumber(etKmDay.text.toString(), 0.0)
                    if (hours <= 0.0 || km <= 0.0) {
                        Toast.makeText(this, "Informe horas e km por dia válidos", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    currentStep = 3
                    renderStep()
                }
                3 -> {
                    val s = lastSuggested ?: return@setOnClickListener
                    binding.etMinPerKm.setText(formatCompactDecimal(s.greenPerKm))
                    binding.etMinPerKmYellow.setText(formatCompactDecimal(s.redPerKm))
                    binding.etMinPerHour.setText(formatCompactDecimal(s.greenPerHour))
                    binding.etMinPerHourYellow.setText(formatCompactDecimal(s.redPerHour))
                    val updated = collectSettingsFromUi()
                    RideStorage.saveSettings(this, updated)
                    refreshHistoryAndHeatmap()
                    dialog.dismiss()
                    Toast.makeText(
                        this,
                        "Filtros aplicados e salvos com sucesso!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        updateDayButtons()
        renderStep()
        dialog.show()
    }

    private fun showDeviceSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_device_settings, null)
        val tvStatus = view.findViewById<TextView>(R.id.tvDialogPermissionStatus)
        settingsDialogStatusText = tvStatus
        tvStatus.text = buildPermissionStatusReport()

        view.findViewById<Button>(R.id.btnDialogGrantAllPermissions).setOnClickListener {
            requestAllStandardPermissions()
        }

        view.findViewById<Button>(R.id.btnDialogGrantOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        view.findViewById<Button>(R.id.btnDialogGrantAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        view.findViewById<Button>(R.id.btnDialogGrantBackground).setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        view.findViewById<Button>(R.id.btnDialogTestNotification).setOnClickListener {
            val dm = resources.displayMetrics
            val sampleOffer = RideOffer(
                id = "test_overlay",
                packageName = DriverSettings.PACKAGE_99,
                appName = "99",
                fareBRL = 24.50,
                pickupDistanceKm = 1.4,
                pickupTimeMin = 5,
                tripDistanceKm = 7.2,
                tripTimeMin = 17,
                originAddress = "Teste de pop-up flutuante",
                destinationAddress = "Toque em qualquer lugar para fechar",
                originRegion = "Centro",
                passengerRating = "4.95",
                timestamp = System.currentTimeMillis(),
                category = "Pop"
            )
            val sampleSettings = collectSettingsFromUi()
            val sampleCalc = RideCalculator.calculate(sampleOffer, sampleSettings)
            val sentViaService = TabletSplitAccessibilityService.showTestPopup(
                settings = sampleSettings,
                onError = { err ->
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                }
            )
            if (!sentViaService) {
                FloatingOverlayManager(this).showSemaphorePopup(
                    packageName = "test_overlay",
                    windowBounds = android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels),
                    offer = sampleOffer,
                    calc = sampleCalc,
                    settings = sampleSettings,
                    onError = { err ->
                        Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                    }
                )
            }
            if (sampleSettings.voiceReadEnabled) {
                voiceSpeaker?.speakRideVerdict(
                    fareBRL = sampleOffer.fareBRL,
                    verdict = sampleCalc.verdict,
                    appName = sampleOffer.appName,
                    bypassCooldown = true
                )
            }
            val viaLabel = if (sentViaService) "via Acessibilidade" else "via Sobrepor Tela"
            Toast.makeText(this, "Teste de pop-up flutuante enviado ($viaLabel)", Toast.LENGTH_SHORT).show()
        }

        attachOcrStateListener()
        updateOcrToggleButtonLabel()

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Fechar", null)
            .create()

        view.findViewById<Button>(R.id.btnDialogDisableAccessibility).setOnClickListener {
            performBankModeDisableAccessibility()
            tvStatus.text = buildPermissionStatusReport()
        }

        view.findViewById<Button>(R.id.btnDialogViewDiagLogs).setOnClickListener {
            showDiagLogsDialog()
        }

        view.findViewById<Button>(R.id.btnDialogAboutApp).setOnClickListener {
            dialog.dismiss()
            showAboutDialog()
        }

        dialog.setOnDismissListener {
            settingsDialogStatusText = null
        }

        dialog.show()
    }

    private fun promptStartMediaProjectionConsent() {
        AlertDialog.Builder(this)
            .setTitle("Ativar OCR 99 (Fallback)")
            .setMessage("A captura de tela (MediaProjection) é usada apenas como alternativa quando a 99 não exibe textos na árvore de acessibilidade.\n\n• Exige sua autorização explícita no diálogo do Android.\n• Não interfere no Uber.\n• É pausada automaticamente em apps de banco.\n• Processa apenas sob demanda para economizar bateria.")
            .setPositiveButton("Continuar") { _, _ ->
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                if (mpm == null) {
                    ClickCertoDiagLog.log("OCR", "MediaProjectionManager indisponível neste dispositivo")
                    Toast.makeText(this, "MediaProjection indisponível neste dispositivo", Toast.LENGTH_LONG).show()
                } else {
                    try {
                        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                    } catch (t: Throwable) {
                        ClickCertoDiagLog.log("OCR", "Erro ao abrir diálogo MediaProjection: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}")
                        Toast.makeText(this, "Erro ao solicitar captura: ${t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun runManualOcrCaptureTest() {
        val useMediaProjection = ScreenCaptureOcrService.isCaptureActive
        val canUseAutoA11y = !useMediaProjection && TabletSplitAccessibilityService.isAutoOcrReady()
        if (!useMediaProjection && !canUseAutoA11y) {
            val detail = (TabletSplitAccessibilityService.lastNativeScreenshotError ?: ScreenCaptureOcrService.lastCaptureError)
                ?.let { "\n\nÚltimo erro: $it" }
                ?: "\n\nStatus atual: ${ScreenCaptureOcrService.lastStartState}"
            AlertDialog.Builder(this)
                .setTitle("Captura OCR Inativa")
                .setMessage("Ative a Acessibilidade do Click Certo (Android 11+) ou autorize a captura de tela (MediaProjection) abaixo.$detail\n\nDeseja autorizar a captura de tela agora?")
                .setPositiveButton("Autorizar Agora") { _, _ ->
                    promptStartMediaProjectionConsent()
                }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val frameHandler: (ScreenCaptureOcrService.CapturedFrame?) -> Unit = frameCallback@{ frame ->
            if (frame == null) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        val err = TabletSplitAccessibilityService.lastNativeScreenshotError
                            ?: ScreenCaptureOcrService.lastCaptureError
                            ?: "frame=null (nenhum frame novo disponível ou tela apagada)"
                        ClickCertoDiagLog.log("OCR_RAW", "TESTE manual falhou: $err")
                        AlertDialog.Builder(this)
                            .setTitle("Teste OCR · Falha na Captura")
                            .setMessage("Não foi possível obter um frame real da tela.\n\nDetalhe: $err")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
                return@frameCallback
            }

            val lastBounds = TabletSplitAccessibilityService.getLast99WindowBounds()
            val targetBounds = if (lastBounds != null && lastBounds.width() > 0 && lastBounds.height() > 0) {
                lastBounds
            } else {
                Rect(0, 0, frame.screenWidth, frame.screenHeight)
            }
            val region = TabletSplitOcrExtractor.resolveRegionForBounds(targetBounds, frame.screenWidth)
            val boundsLabel = if (lastBounds != null) "Painel 99" else "Tela cheia (sem janela 99 recente)"
            val tempExtractor = TabletSplitOcrExtractor()
            tempExtractor.analyzeRawPreview(
                fullScreenBitmap = frame.bitmap,
                paneBounds = targetBounds,
                region = region,
                screenWidth = frame.screenWidth,
                screenHeight = frame.screenHeight
            ) { lines, cropInfo, error ->
                runOnUiThread {
                    binding.root.post {
                        try { tempExtractor.close() } catch (_: Throwable) {}
                        try {
                            if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                        } catch (_: Throwable) {}
                    }
                    if (!isFinishing && !isDestroyed) {
                        val msg = if (error != null) {
                            "Alvo: $boundsLabel (${region.label})\n$cropInfo\n\nErro: $error"
                        } else if (lines.isEmpty()) {
                            "Alvo: $boundsLabel (${region.label})\n$cropInfo\n\nNenhuma linha de texto reconhecida pelo ML Kit."
                        } else {
                            "Alvo: $boundsLabel (${region.label})\n$cropInfo\nLinhas reconhecidas: ${lines.size}\n\n" +
                                lines.take(25).joinToString("\n")
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Resultado Bruto do OCR")
                            .setMessage(msg)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
        }
        val accepted = if (useMediaProjection) {
            ScreenCaptureOcrService.requestCaptureFrame(bypassCooldown = true, onResult = frameHandler)
        } else {
            TabletSplitAccessibilityService.captureFrameViaAccessibility(frameHandler)
        }
        if (!accepted) {
            val err = TabletSplitAccessibilityService.lastNativeScreenshotError
                ?: ScreenCaptureOcrService.lastCaptureError
                ?: ScreenCaptureOcrService.lastStartState
            Toast.makeText(this, "Captura recusada: $err", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Capturando frame real e executando OCR...", Toast.LENGTH_SHORT).show()
        }
    }

    private fun attachOcrStateListener() {
        ScreenCaptureOcrService.setStateListener { active, status ->
            if (!isFinishing && !isDestroyed) {
                updateOcrToggleButtonLabel()
                updatePermissionStatus()
                if (active || status.startsWith("Falha") || status.startsWith("Permissão") || status.startsWith("MediaProjection encerrado")) {
                    Toast.makeText(this, "OCR 99: $status", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun handleToggleOcrCaptureClick() {
        if (ScreenCaptureOcrService.isCaptureActive) {
            AlertDialog.Builder(this)
                .setTitle("Desativar OCR 99")
                .setMessage("Deseja encerrar a captura de tela do fallback OCR da 99? A leitura principal pela Acessibilidade continuará funcionando normalmente.")
                .setPositiveButton("Desativar") { _, _ ->
                    ScreenCaptureOcrService.stop(applicationContext)
                    binding.root.postDelayed({
                        updateOcrToggleButtonLabel()
                        updatePermissionStatus()
                    }, 250L)
                }
                .setNegativeButton("Cancelar", null)
                .show()
        } else {
            promptStartMediaProjectionConsent()
        }
    }

    private fun updateOcrToggleButtonLabel() {
        val mediaProjectionActive = ScreenCaptureOcrService.isCaptureActive
        val autoNativeOcrActive = isAccessibilityEnabled() && TabletSplitAccessibilityService.isAutoOcrReady()

        if (mediaProjectionActive) {
            binding.layoutTopOcrBanner.visibility = View.GONE
            binding.tvInlineOcrStatus.text = "Leitura Visual (OCR): ATIVA (${ScreenCaptureOcrService.lastFrameSize}) — lendo cartões da 99 e InDrive."
            binding.tvInlineOcrStatus.setTextColor(Color.parseColor("#34D399"))
            binding.btnInlineToggleOcrCapture.text = "Desativar Leitura Visual (OCR Ativo)"
            binding.btnInlineToggleOcrCapture.setTextColor(Color.parseColor("#34D399"))
        } else if (autoNativeOcrActive) {
            binding.layoutTopOcrBanner.visibility = View.GONE
            binding.tvInlineOcrStatus.text = "Leitura Visual (OCR): AUTOMÁTICA (via Acessibilidade) — lendo 99 e InDrive automaticamente."
            binding.tvInlineOcrStatus.setTextColor(Color.parseColor("#34D399"))
            binding.btnInlineToggleOcrCapture.text = "OCR Automático Ligado (Ativar Extra se precisar)"
            binding.btnInlineToggleOcrCapture.setTextColor(Color.parseColor("#34D399"))
        } else {
            val reason = (TabletSplitAccessibilityService.lastNativeScreenshotError ?: ScreenCaptureOcrService.lastCaptureError)
                ?.let { " ($it)" }
                .orEmpty()
            val needsVisualOcr = binding.cbRead99.isChecked || binding.cbReadInDrive.isChecked
            binding.layoutTopOcrBanner.visibility = if (needsVisualOcr) View.VISIBLE else View.GONE
            binding.tvTopOcrBannerText.text = if (TabletSplitAccessibilityService.isNativeScreenshotBlocked) {
                "Desative e reative a Acessibilidade (ou toque em Ativar OCR) para ler a 99"
            } else if (reason.isNotEmpty()) {
                "OCR 99 inativo$reason — toque para ativar"
            } else {
                "99 oculta textos na tela — ative a Acessibilidade ou o OCR"
            }
            binding.tvInlineOcrStatus.text = "Leitura Visual (OCR): Inativa$reason — ative a Acessibilidade (automático) ou toque abaixo."
            binding.tvInlineOcrStatus.setTextColor(Color.parseColor("#FBBF24"))
            binding.btnInlineToggleOcrCapture.text = "Ativar Leitura Visual (OCR 99)"
            binding.btnInlineToggleOcrCapture.setTextColor(Color.parseColor("#38BDF8"))
        }
    }

    private fun performBankModeDisableAccessibility() {
        selectedClickerEnabled = false
        updateClickerToggleButton()
        val updated = collectSettingsFromUi().copy(
            clickerEnabled = false,
            floatingBarKeepOpen = false,
            floatingBarKeepPlaying = false
        )
        RideStorage.saveSettings(this, updated)
        KeepAliveAutomationService.setPausedByBankMode(applicationContext, true)
        val disabledSelf = TabletSplitAccessibilityService.disableServiceCompletely()
        ScreenCaptureOcrService.stop(applicationContext)
        KeepAliveAutomationService.stop(applicationContext)
        updateFloatingBarButtonLabel()
        updateOcrToggleButtonLabel()
        updatePermissionStatus()

        binding.root.postDelayed({
            updatePermissionStatus()
            val stillEnabled = isAccessibilityEnabled()
            val msg = if (!stillEnabled) {
                "Modo Banco ativado: clicador parado e Serviço de Acessibilidade desativado no Android."
            } else if (disabledSelf) {
                "Solicitação enviada ao Android. Se algum banco continuar exibindo alerta, toque em Abrir Configurações e desligue o serviço manualmente."
            } else {
                "Acessibilidade não está em execução ou precisa ser desligada nas Configurações do Android antes de usar bancos."
            }
            AlertDialog.Builder(this)
                .setTitle("Modo Banco · Proteção")
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .setNeutralButton("Abrir Acessibilidade") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .show()
        }, 280L)
    }

    private fun showDiagLogsDialog() {
        val logText = ClickCertoDiagLog.snapshotText()
        val tv = TextView(this).apply {
            text = logText
            textSize = 11.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setBackgroundColor(Color.parseColor("#0B0F17"))
            setPadding(32, 28, 32, 28)
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = android.widget.ScrollView(this).apply {
            addView(tv)
        }
        AlertDialog.Builder(this)
            .setTitle("Logs de Diagnóstico (99 / Clicador)")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .setNeutralButton("Copiar") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("ClickCertoLogs", ClickCertoDiagLog.snapshotText()))
                Toast.makeText(this, "Logs copiados", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Limpar") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Limpar logs")
                    .setMessage("Deseja limpar todos os logs de diagnóstico desta sessão?")
                    .setPositiveButton("Limpar") { _, _ ->
                        ClickCertoDiagLog.clear()
                        Toast.makeText(this, "Logs limpos", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .show()
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAllStandardPermissions() {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissionsLauncher.launch(list.toTypedArray())
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        if (isBatteryUnrestricted()) {
            updatePermissionStatus()
            Toast.makeText(this, "Segundo plano já está liberado (Sem restrição)", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            batteryOptLauncher.launch(intent)
        } catch (_: Exception) {
            openAppInfoForBattery()
        }
    }

    private fun openAppInfoForBattery() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(
                this,
                "Toque em Bateria → selecione 'Não restrito'",
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Abra Configurações → Aplicativos → Click Certo → Bateria", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.contains(packageName, ignoreCase = true)
    }

    private fun isBatteryUnrestricted(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun setupTabs() {
        fun styleNavItem(icon: ImageView, label: TextView, active: Boolean) {
            val color = Color.parseColor(if (active) "#34D399" else "#94A3B8")
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(color))
            label.setTextColor(color)
        }

        fun selectTab(tab: Int) {
            activeTab = tab

            binding.scrollTabGanhos.visibility = if (tab == 1) View.VISIBLE else View.GONE
            binding.scrollTabClicador.visibility = if (tab == 2) View.VISIBLE else View.GONE
            binding.scrollTabHistorico.visibility = if (tab == 3) View.VISIBLE else View.GONE
            binding.scrollTabCalor.visibility = if (tab == 4) View.VISIBLE else View.GONE
            binding.scrollTabRadar.visibility = if (tab == 5) View.VISIBLE else View.GONE

            styleNavItem(binding.ivNavGanhos, binding.tvNavGanhos, tab == 1)
            styleNavItem(binding.ivNavClicador, binding.tvNavClicador, tab == 2)
            styleNavItem(binding.ivNavHistorico, binding.tvNavHistorico, tab == 3)
            styleNavItem(binding.ivNavCalor, binding.tvNavCalor, tab == 4)
            styleNavItem(binding.ivNavRadar, binding.tvNavRadar, tab == 5)

            if (tab != 4) {
                binding.hexHeatmapView.onPause()
                binding.spHexPickerMapView.onPause()
                binding.spRiskHexPickerMapView.onPause()
            }

            if (tab == 3 && historyDirty) {
                binding.scrollTabHistorico.post {
                    if (activeTab == 3 && historyDirty) {
                        renderHistoryCards(cachedCards)
                    }
                }
            }
            if (tab == 4) {
                binding.scrollTabCalor.post {
                    if (activeTab != 4) return@post
                    when (calorSubTab) {
                        "auto" -> {
                            binding.hexHeatmapView.onPause()
                            binding.spRiskHexPickerMapView.onPause()
                            binding.spHexPickerMapView.ensureInitialized()
                            binding.spHexPickerMapView.onResume()
                            binding.spHexPickerMapView.setState(
                                selectedHexGridMode,
                                selectedPreferredHexKeys,
                                selectedHexBrush,
                                selectedHexPaintAdd
                            )
                        }
                        "risk" -> {
                            binding.hexHeatmapView.onPause()
                            binding.spHexPickerMapView.onPause()
                            binding.spRiskHexPickerMapView.setRiskTheme(true)
                            binding.spRiskHexPickerMapView.ensureInitialized()
                            binding.spRiskHexPickerMapView.onResume()
                            binding.spRiskHexPickerMapView.setState(
                                selectedRiskHexGridMode,
                                selectedRiskHexKeys,
                                selectedRiskHexBrush,
                                selectedRiskHexPaintAdd
                            )
                        }
                        else -> {
                            binding.spHexPickerMapView.onPause()
                            binding.spRiskHexPickerMapView.onPause()
                            binding.hexHeatmapView.ensureInitialized()
                            binding.hexHeatmapView.onResume()
                            if (heatmapDirty) {
                                renderHeatmapSection(cachedHeatmapCards)
                            }
                        }
                    }
                }
            }
        }

        binding.navGanhos.setOnClickListener { selectTab(1) }
        binding.navClicador.setOnClickListener { selectTab(2) }
        binding.navHistorico.setOnClickListener { selectTab(3) }
        binding.navCalor.setOnClickListener { selectTab(4) }
        binding.navRadar.setOnClickListener { selectTab(5) }

        selectTab(1)
    }

    private fun setupSpinners() {
        val positions = listOf("Lado esquerdo", "Centro", "Lado direito")
        binding.spinnerPopupPosition.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, positions)

        val nightModes = listOf(
            "Automático (18h às 6h)",
            "Sempre noite (suave)",
            "Sempre dia (vibrante)"
        )
        binding.spinnerPopupNightMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, nightModes)

        val regionModes = listOf(
            "Dentro da região OU levando para ela (Rec.)",
            "Só embarque dentro da região",
            "Só destino levando para a região",
            "Embarque E destino na região"
        )
        binding.spinnerAutoAcceptRegionMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, regionModes)

        val riskModes = listOf(
            "Início OU Final em área de risco (Rec.)",
            "Só início (embarque) na área",
            "Só final (destino) na área"
        )
        binding.spinnerRiskAlertMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, riskModes)

        val radarDistances = listOf(
            "300 metros",
            "400 metros (Rec.)",
            "500 metros",
            "600 metros"
        )
        binding.spinnerRadarDistance.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, radarDistances)

        val plateDigits = (0..9).map { d ->
            "$d (${SpRodizioHelper.dayNameForPlateDigit(d)})"
        }
        binding.spinnerRodizioPlateDigit.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, plateDigits)

        val rodizioIntervals = listOf(
            "A cada 15 minutos",
            "A cada 30 minutos (Rec.)",
            "A cada 1 hora",
            "A cada 2 horas",
            "Apenas 1 vez por dia",
            "Em toda corrida"
        )
        binding.spinnerRodizioVoiceInterval.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, rodizioIntervals)

        binding.spinnerVoiceStyle.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            RideVoiceSpeaker.VOICE_STYLES.map { it.second }
        )
        populateTtsVoiceSpinner(emptyList())
    }

    private fun setupSpHexAndAutoAcceptControls() {
        data class SpJump(val name: String, val lat: Double, val lng: Double, val zoom: Double)
        val neighborhoods = listOf(
            SpJump("Centro", -23.5505, -46.6333, 12.0),
            SpJump("Serra Cantareira", -23.4375, -46.6365, 10.0),
            SpJump("Guarulhos", -23.4543, -46.5333, 10.5),
            SpJump("Mairiporã", -23.3189, -46.5869, 10.0),
            SpJump("Paulista", -23.5614, -46.6559, 13.5),
            SpJump("Pinheiros", -23.5673, -46.6939, 13.5),
            SpJump("Tatuapé", -23.5401, -46.5766, 13.0),
            SpJump("Penha", -23.5249, -46.5442, 13.0),
            SpJump("Moema", -23.6012, -46.6657, 13.5),
            SpJump("Vila Mariana", -23.5892, -46.6347, 13.5),
            SpJump("Santana", -23.5028, -46.6258, 13.0),
            SpJump("Barra Funda", -23.5256, -46.6673, 13.0),
            SpJump("Itaquera", -23.5425, -46.4562, 12.5),
            SpJump("Morumbi", -23.6001, -46.7165, 13.0),
            SpJump("Congonhas", -23.6261, -46.6564, 13.0)
        )
        val density = resources.displayMetrics.density
        binding.llSpNeighborhoodChips.removeAllViews()
        for (spot in neighborhoods) {
            val chip = Button(this).apply {
                text = spot.name
                isAllCaps = false
                textSize = 11f
                setTextColor(Color.parseColor("#E2E8F0"))
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (30 * density).toInt()
                minHeight = (30 * density).toInt()
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                setOnClickListener {
                    binding.spHexPickerMapView.ensureInitialized()
                    binding.spHexPickerMapView.jumpTo(spot.lat, spot.lng, spot.zoom)
                }
            }
            binding.llSpNeighborhoodChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30 * density).toInt()
                ).apply { marginEnd = (6 * density).toInt() }
            )
        }

        fun updateSubTabUi() {
            val isHeat = calorSubTab == "heat"
            val isAuto = calorSubTab == "auto"
            val isRisk = calorSubTab == "risk"
            binding.llCalorHeatmapSection.visibility = if (isHeat) View.VISIBLE else View.GONE
            binding.llCalorAutoAcceptSection.visibility = if (isAuto) View.VISIBLE else View.GONE
            binding.llCalorRiskAreaSection.visibility = if (isRisk) View.VISIBLE else View.GONE

            binding.btnCalorSubHeat.backgroundTintList =
                ColorStateList.valueOf(Color.parseColor(if (isHeat) "#059669" else "#1E293B"))
            binding.btnCalorSubHeat.setTextColor(Color.parseColor(if (isHeat) "#FFFFFF" else "#CBD5E1"))

            binding.btnCalorSubAuto.backgroundTintList =
                ColorStateList.valueOf(Color.parseColor(if (isAuto) "#059669" else "#1E293B"))
            binding.btnCalorSubAuto.setTextColor(Color.parseColor(if (isAuto) "#FFFFFF" else "#CBD5E1"))

            binding.btnCalorSubRisk.backgroundTintList =
                ColorStateList.valueOf(Color.parseColor(if (isRisk) "#DC2626" else "#1E293B"))
            binding.btnCalorSubRisk.setTextColor(Color.parseColor(if (isRisk) "#FFFFFF" else "#FCA5A5"))

            binding.scrollTabCalor.post {
                when {
                    isAuto -> {
                        binding.hexHeatmapView.onPause()
                        binding.spRiskHexPickerMapView.onPause()
                        binding.spHexPickerMapView.ensureInitialized()
                        binding.spHexPickerMapView.onResume()
                        binding.spHexPickerMapView.setState(
                            selectedHexGridMode,
                            selectedPreferredHexKeys,
                            selectedHexBrush,
                            selectedHexPaintAdd
                        )
                    }
                    isRisk -> {
                        binding.hexHeatmapView.onPause()
                        binding.spHexPickerMapView.onPause()
                        binding.spRiskHexPickerMapView.setRiskTheme(true)
                        binding.spRiskHexPickerMapView.ensureInitialized()
                        binding.spRiskHexPickerMapView.onResume()
                        binding.spRiskHexPickerMapView.setState(
                            selectedRiskHexGridMode,
                            selectedRiskHexKeys,
                            selectedRiskHexBrush,
                            selectedRiskHexPaintAdd
                        )
                    }
                    else -> {
                        binding.spHexPickerMapView.onPause()
                        binding.spRiskHexPickerMapView.onPause()
                        binding.hexHeatmapView.ensureInitialized()
                        binding.hexHeatmapView.onResume()
                        if (heatmapDirty) renderHeatmapSection(cachedHeatmapCards)
                    }
                }
            }
        }

        binding.btnCalorSubHeat.setOnClickListener {
            calorSubTab = "heat"
            updateSubTabUi()
        }
        binding.btnCalorSubAuto.setOnClickListener {
            calorSubTab = "auto"
            updateSubTabUi()
        }
        binding.btnCalorSubRisk.setOnClickListener {
            calorSubTab = "risk"
            updateSubTabUi()
        }

        binding.btnHexModeAuto.setOnClickListener {
            selectedHexGridMode = "auto"
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexModeMacro.setOnClickListener {
            selectedHexGridMode = "e"
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexMode500m.setOnClickListener {
            selectedHexGridMode = "z"
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexMode500m2.setOnClickListener {
            selectedHexGridMode = "a"
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexBrush0.setOnClickListener {
            selectedHexBrush = 0
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexBrush1.setOnClickListener {
            selectedHexBrush = 1
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexBrush2.setOnClickListener {
            selectedHexBrush = 2
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexPaintMode.setOnClickListener {
            selectedHexPaintAdd = !selectedHexPaintAdd
            if (selectedHexPaintAdd && selectedPreferredHexKeys.isNotEmpty()) {
                val healed = RideStorage.healAndJoinSpHexKeys(selectedPreferredHexKeys)
                if (healed != selectedPreferredHexKeys) {
                    pushSpHexUndoSnapshot()
                    selectedPreferredHexKeys = healed
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                }
            }
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        binding.btnHexClearAll.setOnClickListener {
            if (selectedPreferredHexKeys.isEmpty()) {
                binding.spHexPickerMapView.clearPendingDrawing()
                Toast.makeText(this, "Nenhuma região marcada para limpar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val count = selectedPreferredHexKeys.size
            AlertDialog.Builder(this)
                .setTitle("Limpar todas as regiões")
                .setMessage("Deseja limpar todas as $count regiões verdes marcadas no mapa?")
                .setPositiveButton("Limpar") { _, _ ->
                    pushSpHexUndoSnapshot()
                    binding.spHexPickerMapView.clearPendingDrawing()
                    selectedPreferredHexKeys = emptySet()
                    updateHexToolbarUi()
                    binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
                    val updated = collectSettingsFromUi()
                    RideStorage.saveSettings(this, updated)
                    Toast.makeText(this, "Regiões limpas", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        binding.btnHexPencil.setOnClickListener {
            selectedHexPencilMode = !selectedHexPencilMode
            binding.spHexPickerMapView.ensureInitialized()
            binding.spHexPickerMapView.setPencilMode(selectedHexPencilMode)
            updateHexToolbarUi()
        }
        binding.btnHexUndo.setOnClickListener {
            performSpHexUndo(binding.spHexPickerMapView)
        }

        binding.spHexPickerMapView.onPreferredKeysChanged = { keys ->
            if (keys != selectedPreferredHexKeys) {
                pushSpHexUndoSnapshot()
                selectedPreferredHexKeys = keys
                updateHexToolbarUi()
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        binding.spHexPickerMapView.onPolygonDrawn = { tier, polygon ->
            pushSpHexUndoSnapshot()
            selectedPreferredHexKeys = RideStorage.fillPolygonSpHexKeys(selectedPreferredHexKeys, tier, polygon)
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(this, "Área desenhada salva em verde!", Toast.LENGTH_SHORT).show()
        }
        binding.spHexPickerMapView.onPendingStrokesChanged = {
            updateHexToolbarUi()
        }

        binding.btnExpandSpHexMap.setOnClickListener {
            openFullscreenSpHexMapDialog()
        }
        binding.btnExpandHeatmap.setOnClickListener {
            openFullscreenHeatmapDialog()
        }

        setupSpRegionChecklistControls()
        setupRiskAreaControls(neighborhoods)

        binding.switchAutoAcceptEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            if (isChecked) {
                showAutoAcceptAppsDialog()
            } else {
                suppressAutoAcceptDialog = true
                binding.switchClicadorAutoAccept.isChecked = false
                suppressAutoAcceptDialog = false
                updateAutoAcceptAppsStatus()
                RideStorage.saveSettings(this, collectSettingsFromUi())
                KeepAliveAutomationService.sync(applicationContext)
                Toast.makeText(this, "Aceite automático desativado", Toast.LENGTH_SHORT).show()
            }
        }

        binding.switchClicadorAutoAccept.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            if (isChecked) {
                showAutoAcceptAppsDialog()
            } else {
                suppressAutoAcceptDialog = true
                binding.switchAutoAcceptEnabled.isChecked = false
                suppressAutoAcceptDialog = false
                updateAutoAcceptAppsStatus()
                RideStorage.saveSettings(this, collectSettingsFromUi())
                KeepAliveAutomationService.sync(applicationContext)
                Toast.makeText(this, "Aceite automático desativado", Toast.LENGTH_SHORT).show()
            }
        }

        val syncAppCheckboxes: (Boolean, Boolean, Boolean) -> Unit = { u, n, d ->
            suppressAutoAcceptDialog = true
            binding.cbAutoAcceptUber.isChecked = u
            binding.cbAutoAccept99.isChecked = n
            binding.cbAutoAcceptInDrive.isChecked = d
            binding.cbClicadorAutoAcceptUber.isChecked = u
            binding.cbClicadorAutoAccept99.isChecked = n
            binding.cbClicadorAutoAcceptInDrive.isChecked = d
            suppressAutoAcceptDialog = false
            updateAutoAcceptAppsStatus()
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }

        binding.cbAutoAcceptUber.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbAutoAcceptUber.isChecked,
                    binding.cbAutoAccept99.isChecked,
                    binding.cbAutoAcceptInDrive.isChecked
                )
            }
        }
        binding.cbAutoAccept99.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbAutoAcceptUber.isChecked,
                    binding.cbAutoAccept99.isChecked,
                    binding.cbAutoAcceptInDrive.isChecked
                )
            }
        }
        binding.cbAutoAcceptInDrive.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbAutoAcceptUber.isChecked,
                    binding.cbAutoAccept99.isChecked,
                    binding.cbAutoAcceptInDrive.isChecked
                )
            }
        }

        binding.cbClicadorAutoAcceptUber.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbClicadorAutoAcceptUber.isChecked,
                    binding.cbClicadorAutoAccept99.isChecked,
                    binding.cbClicadorAutoAcceptInDrive.isChecked
                )
            }
        }
        binding.cbClicadorAutoAccept99.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbClicadorAutoAcceptUber.isChecked,
                    binding.cbClicadorAutoAccept99.isChecked,
                    binding.cbClicadorAutoAcceptInDrive.isChecked
                )
            }
        }
        binding.cbClicadorAutoAcceptInDrive.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoAcceptDialog) {
                syncAppCheckboxes(
                    binding.cbClicadorAutoAcceptUber.isChecked,
                    binding.cbClicadorAutoAccept99.isChecked,
                    binding.cbClicadorAutoAcceptInDrive.isChecked
                )
            }
        }

        binding.btnAutoAcceptStartTime.setOnClickListener {
            TimePickerDialog(
                this,
                { _, h, m ->
                    selectedAutoAcceptStartHour = h.coerceIn(0, 23)
                    selectedAutoAcceptStartMinute = m.coerceIn(0, 59)
                    updateAutoAcceptScheduleButtons()
                    updateAutoAcceptAppsStatus()
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                },
                selectedAutoAcceptStartHour,
                selectedAutoAcceptStartMinute,
                true
            ).show()
        }
        binding.btnAutoAcceptEndTime.setOnClickListener {
            TimePickerDialog(
                this,
                { _, h, m ->
                    selectedAutoAcceptEndHour = h.coerceIn(0, 23)
                    selectedAutoAcceptEndMinute = m.coerceIn(0, 59)
                    updateAutoAcceptScheduleButtons()
                    updateAutoAcceptAppsStatus()
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                },
                selectedAutoAcceptEndHour,
                selectedAutoAcceptEndMinute,
                true
            ).show()
        }
        binding.cbAutoAcceptScheduleEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            updateAutoAcceptAppsStatus()
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            KeepAliveAutomationService.sync(applicationContext)
            val window = RideStorage.formatAutoAcceptScheduleWindow(updated)
            val msg = when {
                !isChecked -> "Aceite por horário desativado"
                updated.preferredHexKeys.none { !RideStorage.isSpHexExclusion(it) } ->
                    "Aceite por horário ($window) salvo! Marque uma região no mapa."
                else -> "Aceite por horário ativo ($window)"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        binding.cbAutoAcceptScheduleRegionOnly.setOnCheckedChangeListener { _, _ ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }
        binding.cbAutoAcceptBlockStops.setOnCheckedChangeListener { _, _ ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }
        binding.cbAutoAcceptBlockCash.setOnCheckedChangeListener { _, _ ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }
        binding.cbAutoAcceptBlockOutOfSp.setOnCheckedChangeListener { _, _ ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }
        binding.cbAutoAcceptBlockLongTrip.setOnCheckedChangeListener { _, _ ->
            if (suppressAutoAcceptDialog) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }

        binding.btnClicadorOpenAutoAccept.setOnClickListener {
            calorSubTab = "auto"
            binding.navCalor.performClick()
            updateSubTabUi()
        }

        binding.btnRadarOpenRiskAreas.setOnClickListener {
            calorSubTab = "risk"
            binding.navCalor.performClick()
            updateSubTabUi()
        }

        binding.btnSaveAutoAccept.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            KeepAliveAutomationService.sync(applicationContext)
            val chosen = buildList {
                if (updated.autoAcceptUber) add("Uber")
                if (updated.autoAccept99) add("99")
                if (updated.autoAcceptInDrive) add("InDrive")
            }
            val window = RideStorage.formatAutoAcceptScheduleWindow(updated)
            val msg = when {
                (updated.autoAcceptEnabled || updated.autoAcceptScheduleEnabled) && chosen.isEmpty() ->
                    "Salvo! Selecione Uber, 99 ou InDrive para ativar o aceite."
                (updated.autoAcceptEnabled || updated.autoAcceptScheduleEnabled) &&
                    (updated.autoAcceptRequireRegion || updated.autoAcceptScheduleRegionOnly) &&
                    updated.preferredHexKeys.none { !RideStorage.isSpHexExclusion(it) } ->
                    "Salvo! Marque ao menos 1 região no mapa para ativar o aceite."
                updated.autoAcceptScheduleEnabled ->
                    "Aceite por horário salvo ($window · ${chosen.joinToString(", ")})"
                updated.autoAcceptEnabled ->
                    "Aceite automático ATIVO (${chosen.joinToString(", ")})"
                else ->
                    "Regiões e parâmetros salvos (aceite auto desligado)"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun showAutoAcceptAppsDialog() {
        val labels = arrayOf("Uber", "99", "InDrive")
        val checked = booleanArrayOf(
            binding.cbAutoAcceptUber.isChecked,
            binding.cbAutoAccept99.isChecked,
            binding.cbAutoAcceptInDrive.isChecked
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle("Aceitar automaticamente em:")
            .setMultiChoiceItems(labels, checked) { _, which, isSelected ->
                checked[which] = isSelected
            }
            .setCancelable(false)
            .setPositiveButton("Confirmar e Ativar", null)
            .setNegativeButton("Cancelar") { _, _ ->
                suppressAutoAcceptDialog = true
                binding.switchAutoAcceptEnabled.isChecked = false
                binding.switchClicadorAutoAccept.isChecked = false
                suppressAutoAcceptDialog = false
                updateAutoAcceptAppsStatus()
                RideStorage.saveSettings(this, collectSettingsFromUi())
                KeepAliveAutomationService.sync(applicationContext)
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!checked[0] && !checked[1] && !checked[2]) {
                    Toast.makeText(
                        this,
                        "Selecione ao menos 1 aplicativo (Uber, 99 ou InDrive).",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                suppressAutoAcceptDialog = true
                binding.cbAutoAcceptUber.isChecked = checked[0]
                binding.cbAutoAccept99.isChecked = checked[1]
                binding.cbAutoAcceptInDrive.isChecked = checked[2]
                binding.cbClicadorAutoAcceptUber.isChecked = checked[0]
                binding.cbClicadorAutoAccept99.isChecked = checked[1]
                binding.cbClicadorAutoAcceptInDrive.isChecked = checked[2]
                binding.switchAutoAcceptEnabled.isChecked = true
                binding.switchClicadorAutoAccept.isChecked = true
                suppressAutoAcceptDialog = false
                updateAutoAcceptAppsStatus()
                val updated = collectSettingsFromUi()
                RideStorage.saveSettings(this, updated)
                KeepAliveAutomationService.sync(applicationContext)
                val chosen = buildList {
                    if (checked[0]) add("Uber")
                    if (checked[1]) add("99")
                    if (checked[2]) add("InDrive")
                }
                Toast.makeText(
                    this,
                    "Aceite automático ATIVO em: ${chosen.joinToString(", ")}",
                    Toast.LENGTH_LONG
                ).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun pushSpHexUndoSnapshot(snapshot: Set<String> = selectedPreferredHexKeys) {
        val copy = LinkedHashSet(snapshot)
        if (spHexUndoStack.peekLast() == copy) return
        spHexUndoStack.addLast(copy)
        while (spHexUndoStack.size > 30) {
            spHexUndoStack.removeFirst()
        }
    }

    private fun performSpHexUndo(activeMap: SpHexPickerMapView): Boolean {
        if (activeMap.undoLastPendingStroke()) {
            updateHexToolbarUi()
            Toast.makeText(this, "Traço anterior desfeito", Toast.LENGTH_SHORT).show()
            return true
        }
        if (spHexUndoStack.isEmpty()) {
            Toast.makeText(this, "Nenhum desenho anterior para desfazer", Toast.LENGTH_SHORT).show()
            return false
        }
        selectedPreferredHexKeys = spHexUndoStack.removeLast()
        binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        if (activeMap !== binding.spHexPickerMapView) {
            activeMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        updateHexToolbarUi()
        RideStorage.saveSettings(this, collectSettingsFromUi())
        Toast.makeText(this, "Desenho anterior desfeito", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun pushRiskHexUndoSnapshot(snapshot: Set<String> = selectedRiskHexKeys) {
        val copy = LinkedHashSet(snapshot)
        if (riskHexUndoStack.peekLast() == copy) return
        riskHexUndoStack.addLast(copy)
        while (riskHexUndoStack.size > 30) {
            riskHexUndoStack.removeFirst()
        }
    }

    private fun performRiskHexUndo(activeMap: SpHexPickerMapView): Boolean {
        if (activeMap.undoLastPendingStroke()) {
            updateRiskHexToolbarUi()
            Toast.makeText(this, "Traço anterior desfeito", Toast.LENGTH_SHORT).show()
            return true
        }
        if (riskHexUndoStack.isEmpty()) {
            Toast.makeText(this, "Nenhuma demarcação anterior para desfazer", Toast.LENGTH_SHORT).show()
            return false
        }
        selectedRiskHexKeys = riskHexUndoStack.removeLast()
        binding.spRiskHexPickerMapView.setState(
            selectedRiskHexGridMode,
            selectedRiskHexKeys,
            selectedRiskHexBrush,
            selectedRiskHexPaintAdd
        )
        if (activeMap !== binding.spRiskHexPickerMapView) {
            activeMap.setState(
                selectedRiskHexGridMode,
                selectedRiskHexKeys,
                selectedRiskHexBrush,
                selectedRiskHexPaintAdd
            )
        }
        updateRiskHexToolbarUi()
        RideStorage.saveSettings(this, collectSettingsFromUi())
        Toast.makeText(this, "Área de risco desfeita", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun updateRiskHexToolbarUi() {
        val active = ColorStateList.valueOf(Color.parseColor("#DC2626"))
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E293B"))
        binding.btnRiskHexModeAuto.backgroundTintList = if (selectedRiskHexGridMode == "auto") active else inactive
        binding.btnRiskHexModeMacro.backgroundTintList = if (selectedRiskHexGridMode == "e") active else inactive
        binding.btnRiskHexMode500m.backgroundTintList = if (selectedRiskHexGridMode == "z") active else inactive
        binding.btnRiskHexMode500m2.backgroundTintList = if (selectedRiskHexGridMode == "a") active else inactive
        binding.btnRiskHexBrush0.backgroundTintList = if (selectedRiskHexBrush == 0) active else inactive
        binding.btnRiskHexBrush1.backgroundTintList = if (selectedRiskHexBrush == 1) active else inactive
        binding.btnRiskHexBrush2.backgroundTintList = if (selectedRiskHexBrush == 2) active else inactive
        binding.btnRiskHexPaintMode.text = if (selectedRiskHexPaintAdd) "+ Marcar" else "− Remover"
        binding.btnRiskHexPaintMode.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (selectedRiskHexPaintAdd) "#DC2626" else "#334155")
        )
        binding.btnRiskHexPencil.backgroundTintList = if (selectedRiskHexPencilMode) active else inactive
        binding.btnRiskHexPencil.text = if (selectedRiskHexPencilMode) "Lápis ATIVO" else "Lápis"
        binding.btnRiskHexPencil.setTextColor(Color.parseColor(if (selectedRiskHexPencilMode) "#FFFFFF" else "#CBD5E1"))

        val canUndo = riskHexUndoStack.isNotEmpty() || binding.spRiskHexPickerMapView.hasPendingDrawing()
        binding.btnRiskHexUndo.isEnabled = canUndo
        binding.btnRiskHexUndo.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (canUndo) "#334155" else "#1E293B")
        )
        binding.btnRiskHexUndo.setTextColor(Color.parseColor(if (canUndo) "#FFFFFF" else "#64748B"))

        val count = selectedRiskHexKeys.count { !RideStorage.isSpHexExclusion(it) }
        binding.tvRiskHexCount.text = when (count) {
            0 -> "0 áreas de risco marcadas"
            1 -> "1 área de risco marcada"
            else -> "$count áreas de risco marcadas"
        }
    }

    private fun setupRiskAreaControls(spots: List<*>) {
        val density = resources.displayMetrics.density
        binding.spRiskHexPickerMapView.setRiskTheme(true)
        binding.llRiskNeighborhoodChips.removeAllViews()
        val riskSpots = listOf(
            Triple("Centro", -23.5505, -46.6333),
            Triple("Paulista", -23.5614, -46.6559),
            Triple("Tatuapé", -23.5401, -46.5766),
            Triple("Penha", -23.5249, -46.5442),
            Triple("Itaquera", -23.5425, -46.4562),
            Triple("Capão", -23.6669, -46.7745),
            Triple("Grajaú", -23.7485, -46.6968),
            Triple("Brasilândia", -23.4578, -46.6915),
            Triple("Guarulhos", -23.4543, -46.5333),
            Triple("Heliópolis", -23.6114, -46.5906),
            Triple("Paraisópolis", -23.6163, -46.7276)
        )
        for ((name, lat, lng) in riskSpots) {
            val chip = Button(this).apply {
                text = name
                isAllCaps = false
                textSize = 11f
                setTextColor(Color.parseColor("#FECACA"))
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#450A0A"))
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (30 * density).toInt()
                minHeight = (30 * density).toInt()
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                setOnClickListener {
                    binding.spRiskHexPickerMapView.setRiskTheme(true)
                    binding.spRiskHexPickerMapView.ensureInitialized()
                    binding.spRiskHexPickerMapView.jumpTo(lat, lng, 13.0)
                }
            }
            binding.llRiskNeighborhoodChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30 * density).toInt()
                ).apply { marginEnd = (6 * density).toInt() }
            )
        }

        binding.switchRiskAlertEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (suppressRiskAreaChange) return@setOnCheckedChangeListener
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(
                this,
                if (isChecked) "Alerta de área de risco ativado" else "Alerta de área de risco desativado",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.spinnerRiskAlertMode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressRiskAreaChange) return
                RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        binding.btnMarkRiskAreaHere.setOnClickListener {
            if (!RadarMonitorController.hasLocationPermission(this)) {
                requestPermissionsLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
                return@setOnClickListener
            }
            val loc = RadarMonitorController.getLastKnownLocation(this)
            if (loc == null) {
                Toast.makeText(this, "Aguardando sinal de GPS para marcar a área de risco...", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val isNew = RideStorage.addRiskAreaAtLatLng(this, loc.latitude, loc.longitude)
            val updated = RideStorage.loadSettings(this)
            selectedRiskHexKeys = updated.riskHexKeys
            suppressRiskAreaChange = true
            binding.switchRiskAlertEnabled.isChecked = updated.riskAreaAlertEnabled
            suppressRiskAreaChange = false
            updateRiskHexToolbarUi()
            binding.spRiskHexPickerMapView.setRiskTheme(true)
            binding.spRiskHexPickerMapView.setState(
                selectedRiskHexGridMode,
                selectedRiskHexKeys,
                selectedRiskHexBrush,
                selectedRiskHexPaintAdd
            )
            Toast.makeText(
                this,
                if (isNew) "Local atual salvo como Área de Risco!" else "Este ponto já estava marcado como Área de Risco.",
                Toast.LENGTH_SHORT
            ).show()
        }

        fun syncRiskMap() {
            updateRiskHexToolbarUi()
            binding.spRiskHexPickerMapView.setRiskTheme(true)
            binding.spRiskHexPickerMapView.setState(
                selectedRiskHexGridMode,
                selectedRiskHexKeys,
                selectedRiskHexBrush,
                selectedRiskHexPaintAdd
            )
        }

        binding.btnRiskHexModeAuto.setOnClickListener { selectedRiskHexGridMode = "auto"; syncRiskMap() }
        binding.btnRiskHexModeMacro.setOnClickListener { selectedRiskHexGridMode = "e"; syncRiskMap() }
        binding.btnRiskHexMode500m.setOnClickListener { selectedRiskHexGridMode = "z"; syncRiskMap() }
        binding.btnRiskHexMode500m2.setOnClickListener { selectedRiskHexGridMode = "a"; syncRiskMap() }
        binding.btnRiskHexBrush0.setOnClickListener { selectedRiskHexBrush = 0; syncRiskMap() }
        binding.btnRiskHexBrush1.setOnClickListener { selectedRiskHexBrush = 1; syncRiskMap() }
        binding.btnRiskHexBrush2.setOnClickListener { selectedRiskHexBrush = 2; syncRiskMap() }

        binding.btnRiskHexPaintMode.setOnClickListener {
            selectedRiskHexPaintAdd = !selectedRiskHexPaintAdd
            syncRiskMap()
        }
        binding.btnRiskHexPencil.setOnClickListener {
            selectedRiskHexPencilMode = !selectedRiskHexPencilMode
            binding.spRiskHexPickerMapView.setRiskTheme(true)
            binding.spRiskHexPickerMapView.ensureInitialized()
            binding.spRiskHexPickerMapView.setPencilMode(selectedRiskHexPencilMode)
            updateRiskHexToolbarUi()
        }
        binding.btnRiskHexUndo.setOnClickListener {
            performRiskHexUndo(binding.spRiskHexPickerMapView)
        }
        binding.btnRiskHexClearAll.setOnClickListener {
            if (selectedRiskHexKeys.isEmpty()) {
                binding.spRiskHexPickerMapView.clearPendingDrawing()
                Toast.makeText(this, "Nenhuma área de risco marcada", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val count = selectedRiskHexKeys.size
            AlertDialog.Builder(this)
                .setTitle("Limpar áreas de risco")
                .setMessage("Deseja remover todas as $count áreas de risco marcadas?")
                .setPositiveButton("Limpar") { _, _ ->
                    pushRiskHexUndoSnapshot()
                    binding.spRiskHexPickerMapView.clearPendingDrawing()
                    selectedRiskHexKeys = emptySet()
                    syncRiskMap()
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                    Toast.makeText(this, "Áreas de risco limpas", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        binding.btnExpandRiskHexMap.setOnClickListener {
            openFullscreenRiskHexMapDialog()
        }

        binding.spRiskHexPickerMapView.onPreferredKeysChanged = { keys ->
            if (keys != selectedRiskHexKeys) {
                pushRiskHexUndoSnapshot()
                selectedRiskHexKeys = keys
                updateRiskHexToolbarUi()
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        binding.spRiskHexPickerMapView.onPolygonDrawn = { tier, polygon ->
            pushRiskHexUndoSnapshot()
            selectedRiskHexKeys = RideStorage.fillPolygonSpHexKeys(selectedRiskHexKeys, tier, polygon)
            syncRiskMap()
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(this, "Área de risco salva em vermelho!", Toast.LENGTH_SHORT).show()
        }
        binding.spRiskHexPickerMapView.onPendingStrokesChanged = {
            updateRiskHexToolbarUi()
        }
    }

    private fun openFullscreenRiskHexMapDialog() {
        binding.spRiskHexPickerMapView.setRiskTheme(true)
        binding.spRiskHexPickerMapView.ensureInitialized()
        val (startLat, startLng, startZoom) = binding.spRiskHexPickerMapView.getViewport()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val tvTitle = TextView(this).apply {
            text = "Área de Risco · SP"
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = Button(this).apply {
            text = "Concluir ✓"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#DC2626"))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(tvTitle)
        topBar.addView(btnClose)
        root.addView(topBar)

        val fsMap = SpHexPickerMapView(this)
        fsMap.setRiskTheme(true)
        fsMap.onPreferredKeysChanged = { keys ->
            if (keys != selectedRiskHexKeys) {
                pushRiskHexUndoSnapshot()
                selectedRiskHexKeys = keys
                updateRiskHexToolbarUi()
                binding.spRiskHexPickerMapView.setState(selectedRiskHexGridMode, selectedRiskHexKeys, selectedRiskHexBrush, selectedRiskHexPaintAdd)
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        fsMap.onPolygonDrawn = { tier, polygon ->
            pushRiskHexUndoSnapshot()
            selectedRiskHexKeys = RideStorage.fillPolygonSpHexKeys(selectedRiskHexKeys, tier, polygon)
            updateRiskHexToolbarUi()
            fsMap.setState(selectedRiskHexGridMode, selectedRiskHexKeys, selectedRiskHexBrush, selectedRiskHexPaintAdd)
            binding.spRiskHexPickerMapView.setState(selectedRiskHexGridMode, selectedRiskHexKeys, selectedRiskHexBrush, selectedRiskHexPaintAdd)
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(this, "Área de risco salva em vermelho!", Toast.LENGTH_SHORT).show()
        }
        root.addView(
            fsMap,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
        )

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            val (endLat, endLng, endZoom) = fsMap.getViewport()
            fsMap.onPause()
            binding.spRiskHexPickerMapView.setState(selectedRiskHexGridMode, selectedRiskHexKeys, selectedRiskHexBrush, selectedRiskHexPaintAdd)
            binding.spRiskHexPickerMapView.setPencilMode(selectedRiskHexPencilMode)
            binding.spRiskHexPickerMapView.jumpTo(endLat, endLng, endZoom)
            binding.spRiskHexPickerMapView.onResume()
        }
        dialog.show()
        fsMap.ensureInitialized()
        fsMap.setState(selectedRiskHexGridMode, selectedRiskHexKeys, selectedRiskHexBrush, selectedRiskHexPaintAdd)
        fsMap.setPencilMode(selectedRiskHexPencilMode)
        fsMap.jumpTo(startLat, startLng, startZoom)
        fsMap.onResume()
    }

    private fun updateAutoAcceptScheduleButtons() {
        binding.btnAutoAcceptStartTime.text =
            "Das: ${RideStorage.formatTimeHHMM(selectedAutoAcceptStartHour, selectedAutoAcceptStartMinute)}"
        binding.btnAutoAcceptEndTime.text =
            "Até: ${RideStorage.formatTimeHHMM(selectedAutoAcceptEndHour, selectedAutoAcceptEndMinute)}"
    }

    private fun updateAutoAcceptAppsStatus() {
        val chosen = buildList {
            if (binding.cbAutoAcceptUber.isChecked) add("Uber")
            if (binding.cbAutoAccept99.isChecked) add("99")
            if (binding.cbAutoAcceptInDrive.isChecked) add("InDrive")
        }
        val enabled = binding.switchAutoAcceptEnabled.isChecked
        val scheduleEnabled = binding.cbAutoAcceptScheduleEnabled.isChecked
        val schedPreview = DriverSettings(
            autoAcceptScheduleEnabled = scheduleEnabled,
            autoAcceptStartHour = selectedAutoAcceptStartHour,
            autoAcceptStartMinute = selectedAutoAcceptStartMinute,
            autoAcceptEndHour = selectedAutoAcceptEndHour,
            autoAcceptEndMinute = selectedAutoAcceptEndMinute
        )
        val inWindowNow = scheduleEnabled && RideStorage.isWithinAutoAcceptSchedule(schedPreview)
        val windowLabel = "${RideStorage.formatTimeHHMM(selectedAutoAcceptStartHour, selectedAutoAcceptStartMinute)}–${RideStorage.formatTimeHHMM(selectedAutoAcceptEndHour, selectedAutoAcceptEndMinute)}"

        val statusTxt = when {
            chosen.isEmpty() -> "Nenhum app"
            scheduleEnabled && inWindowNow -> "Horário ATIVO $windowLabel: ${chosen.joinToString(", ")}"
            scheduleEnabled -> "Agendado $windowLabel (Aguardando)"
            enabled -> "Ativo: ${chosen.joinToString(", ")}"
            else -> "Pronto: ${chosen.joinToString(", ")}"
        }
        val statusColor = Color.parseColor(
            when {
                chosen.isEmpty() -> "#FBBF24"
                scheduleEnabled && inWindowNow -> "#34D399"
                scheduleEnabled -> "#FBBF24"
                enabled -> "#34D399"
                else -> "#94A3B8"
            }
        )
        binding.tvAutoAcceptAppsStatus.text = statusTxt
        binding.tvAutoAcceptAppsStatus.setTextColor(statusColor)
        binding.tvClicadorAutoAcceptAppsStatus.text = statusTxt
        binding.tvClicadorAutoAcceptAppsStatus.setTextColor(statusColor)
    }

    private fun updateHexToolbarUi() {
        val active = ColorStateList.valueOf(Color.parseColor("#059669"))
        val inactive = ColorStateList.valueOf(Color.parseColor("#1E293B"))
        binding.btnHexModeAuto.backgroundTintList = if (selectedHexGridMode == "auto") active else inactive
        binding.btnHexModeMacro.backgroundTintList = if (selectedHexGridMode == "e") active else inactive
        binding.btnHexMode500m.backgroundTintList = if (selectedHexGridMode == "z") active else inactive
        binding.btnHexMode500m2.backgroundTintList = if (selectedHexGridMode == "a") active else inactive
        binding.btnHexBrush0.backgroundTintList = if (selectedHexBrush == 0) active else inactive
        binding.btnHexBrush1.backgroundTintList = if (selectedHexBrush == 1) active else inactive
        binding.btnHexBrush2.backgroundTintList = if (selectedHexBrush == 2) active else inactive
        binding.btnHexPaintMode.text = if (selectedHexPaintAdd) "+ Marcar" else "− Remover"
        binding.btnHexPaintMode.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (selectedHexPaintAdd) "#047857" else "#9F1239")
        )
        binding.btnHexPencil.backgroundTintList = if (selectedHexPencilMode) active else inactive
        binding.btnHexPencil.text = if (selectedHexPencilMode) "✏️ Lápis ATIVO" else "✏️ Lápis (Desenhar área)"
        binding.btnHexPencil.setTextColor(Color.parseColor(if (selectedHexPencilMode) "#FFFFFF" else "#E2E8F0"))
        binding.tvHexPencilHint.visibility = if (selectedHexPencilMode) View.VISIBLE else View.GONE

        val canUndo = spHexUndoStack.isNotEmpty() || binding.spHexPickerMapView.hasPendingDrawing()
        binding.btnHexUndo.isEnabled = canUndo
        binding.btnHexUndo.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (canUndo) "#334155" else "#1E293B")
        )
        binding.btnHexUndo.setTextColor(Color.parseColor(if (canUndo) "#FFFFFF" else "#64748B"))

        var macro = 0
        var bairro = 0
        var micro = 0
        for (k in selectedPreferredHexKeys) {
            if (RideStorage.isSpHexExclusion(k)) continue
            val tier = RideStorage.parseSpHexKey(k)?.first ?: continue
            when (tier) {
                "e", "d" -> macro++
                "c", "z" -> bairro++
                else -> micro++
            }
        }
        val posTotal = macro + bairro + micro
        binding.tvPreferredHexCount.text = when {
            posTotal == 0 -> "0 regiões selecionadas"
            else -> "$posTotal regiões ($macro macro · $bairro bairro · $micro micro)"
        }
        renderSpRegionChecklist()
    }

    private fun openFullscreenSpHexMapDialog() {
        binding.spHexPickerMapView.ensureInitialized()
        val (startLat, startLng, startZoom) = binding.spHexPickerMapView.getViewport()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        val tvCount = TextView(this).apply {
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#34D399"))
        }
        topBar.addView(
            tvCount,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        )

        fun makeCompactBtn(label: String): Button = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            minimumWidth = 0
            minWidth = 0
            minimumHeight = dp(32)
            minHeight = dp(32)
            setPadding(dp(10), 0, dp(10), 0)
        }

        val btnDone = makeCompactBtn("Concluir ✓").apply {
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(
            btnDone,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
        )
        root.addView(
            topBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val toolsScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(10), dp(2), dp(10), dp(6))
        }
        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPencil = makeCompactBtn("✏️ Lápis")
        val btnUndo = makeCompactBtn("↩ Voltar")
        val btnBrush0 = makeCompactBtn("1 hex")
        val btnBrush1 = makeCompactBtn("7 hex")
        val btnBrush2 = makeCompactBtn("19 hex")
        val btnMode = makeCompactBtn("+ Marcar")
        for (b in listOf(btnPencil, btnUndo, btnBrush0, btnBrush1, btnBrush2, btnMode)) {
            toolsRow.addView(
                b,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                    marginEnd = dp(6)
                }
            )
        }
        toolsScroll.addView(toolsRow)
        root.addView(
            toolsScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val scaleScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#0B1220"))
            setPadding(dp(10), dp(4), dp(10), dp(6))
        }
        val scaleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scaleChoices = listOf(
            "auto" to "Auto (Zoom)",
            "e" to "Macro 6 km",
            "z" to "Bairro 500 m",
            "a" to "Micro 500 m²"
        )
        val scaleButtons = mutableMapOf<String, Button>()
        for ((modeKey, label) in scaleChoices) {
            val sb = makeCompactBtn(label)
            scaleButtons[modeKey] = sb
            scaleRow.addView(
                sb,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                    marginEnd = dp(6)
                }
            )
        }
        scaleScroll.addView(scaleRow)
        root.addView(
            scaleScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val tvFsPencilBanner = TextView(this).apply {
            text = "Modo Lápis ativo: desenhe até as linhas se encontrarem para salvar toda a área (toque em Lápis p/ mover o mapa)."
            textSize = 11f
            setTextColor(Color.parseColor("#6EE7B7"))
            setBackgroundColor(Color.parseColor("#0D2E25"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = if (selectedHexPencilMode) View.VISIBLE else View.GONE
        }
        root.addView(
            tvFsPencilBanner,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val fsMap = SpHexPickerMapView(this)
        root.addView(
            fsMap,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        fun updateFsControls() {
            val activeTint = ColorStateList.valueOf(Color.parseColor("#059669"))
            val inactiveTint = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            btnPencil.backgroundTintList = if (selectedHexPencilMode) activeTint else inactiveTint
            btnPencil.text = if (selectedHexPencilMode) "✏️ Lápis ATIVO" else "✏️ Lápis"
            tvFsPencilBanner.visibility = if (selectedHexPencilMode) View.VISIBLE else View.GONE

            val canUndo = spHexUndoStack.isNotEmpty() || fsMap.hasPendingDrawing()
            btnUndo.isEnabled = canUndo
            btnUndo.backgroundTintList = ColorStateList.valueOf(
                Color.parseColor(if (canUndo) "#334155" else "#1E293B")
            )
            btnUndo.setTextColor(Color.parseColor(if (canUndo) "#FFFFFF" else "#64748B"))

            btnBrush0.backgroundTintList = if (selectedHexBrush == 0) activeTint else inactiveTint
            btnBrush1.backgroundTintList = if (selectedHexBrush == 1) activeTint else inactiveTint
            btnBrush2.backgroundTintList = if (selectedHexBrush == 2) activeTint else inactiveTint
            btnMode.text = if (selectedHexPaintAdd) "+ Marcar" else "− Remover"
            btnMode.backgroundTintList = ColorStateList.valueOf(
                Color.parseColor(if (selectedHexPaintAdd) "#047857" else "#9F1239")
            )
            for ((k, btn) in scaleButtons) {
                btn.backgroundTintList = if (selectedHexGridMode == k) activeTint else inactiveTint
            }
            val posCount = selectedPreferredHexKeys.count { !RideStorage.isSpHexExclusion(it) }
            tvCount.text = if (posCount == 1) "1 região marcada" else "$posCount regiões marcadas"
        }

        btnPencil.setOnClickListener {
            selectedHexPencilMode = !selectedHexPencilMode
            fsMap.setPencilMode(selectedHexPencilMode)
            updateFsControls()
            updateHexToolbarUi()
        }
        btnUndo.setOnClickListener {
            performSpHexUndo(fsMap)
            updateFsControls()
        }
        btnBrush0.setOnClickListener {
            selectedHexBrush = 0
            updateFsControls()
            updateHexToolbarUi()
            fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        btnBrush1.setOnClickListener {
            selectedHexBrush = 1
            updateFsControls()
            updateHexToolbarUi()
            fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        btnBrush2.setOnClickListener {
            selectedHexBrush = 2
            updateFsControls()
            updateHexToolbarUi()
            fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        btnMode.setOnClickListener {
            selectedHexPaintAdd = !selectedHexPaintAdd
            if (selectedHexPaintAdd && selectedPreferredHexKeys.isNotEmpty()) {
                val healed = RideStorage.healAndJoinSpHexKeys(selectedPreferredHexKeys)
                if (healed != selectedPreferredHexKeys) {
                    pushSpHexUndoSnapshot()
                    selectedPreferredHexKeys = healed
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                }
            }
            updateFsControls()
            updateHexToolbarUi()
            fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        }
        for ((modeKey, btn) in scaleButtons) {
            btn.setOnClickListener {
                selectedHexGridMode = modeKey
                updateFsControls()
                updateHexToolbarUi()
                fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
                binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
            }
        }

        fsMap.onPreferredKeysChanged = { keys ->
            if (keys != selectedPreferredHexKeys) {
                pushSpHexUndoSnapshot()
                selectedPreferredHexKeys = keys
                updateFsControls()
                updateHexToolbarUi()
                binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
                RideStorage.saveSettings(this, collectSettingsFromUi())
            }
        }
        fsMap.onPolygonDrawn = { tier, polygon ->
            pushSpHexUndoSnapshot()
            selectedPreferredHexKeys = RideStorage.fillPolygonSpHexKeys(selectedPreferredHexKeys, tier, polygon)
            updateFsControls()
            updateHexToolbarUi()
            fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(this, "Área desenhada salva em verde!", Toast.LENGTH_SHORT).show()
        }
        fsMap.onPendingStrokesChanged = {
            updateFsControls()
        }

        updateFsControls()
        dialog.setContentView(root)
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )

        fsMap.ensureInitialized()
        fsMap.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
        fsMap.setPencilMode(selectedHexPencilMode)
        fsMap.jumpTo(startLat, startLng, startZoom)
        fsMap.onResume()

        dialog.setOnDismissListener {
            val (endLat, endLng, endZoom) = fsMap.getViewport()
            fsMap.onPause()
            binding.spHexPickerMapView.setState(selectedHexGridMode, selectedPreferredHexKeys, selectedHexBrush, selectedHexPaintAdd)
            binding.spHexPickerMapView.setPencilMode(selectedHexPencilMode)
            binding.spHexPickerMapView.jumpTo(endLat, endLng, endZoom)
            updateHexToolbarUi()
            RideStorage.saveSettings(this, collectSettingsFromUi())
        }

        dialog.show()
    }

    private fun openFullscreenHeatmapDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val tvTitle = TextView(this).apply {
            text = if (selectedHeatmapHour == null) {
                "Mapa de Calor (Grade 500 m)"
            } else {
                String.format(Locale("pt", "BR"), "Mapa de Calor · %02dh", selectedHeatmapHour)
            }
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        topBar.addView(
            tvTitle,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val btnClose = Button(this).apply {
            text = "Fechar ✕"
            isAllCaps = false
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            minimumWidth = 0
            minWidth = 0
            minimumHeight = dp(34)
            minHeight = dp(34)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(btnClose, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)))
        root.addView(
            topBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val fsHeat = RealHexMapView(this)
        root.addView(
            fsHeat,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val tvZoneInfo = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            text = "Toque em qualquer hexágono colorido para ver detalhes da região."
        }
        root.addView(
            tvZoneInfo,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        fun renderZoneInfo(zone: HeatmapHexZone) {
            val nextHour = (zone.peakHour + 1) % 24
            val peakStr = String.format(Locale("pt", "BR"), "%02dh–%02dh", zone.peakHour, nextHour)
            tvZoneInfo.text = "${zone.region} · Aceite ${zone.acceptRatePct}% (${zone.acceptedCount}/${zone.totalOffers}) · " +
                "${RideCalculator.formatBRL(zone.avgPerHour)}/h · ${RideCalculator.formatBRL(zone.avgPerKm)}/km · Pico $peakStr"
            showSelectedHexZoneDetail(zone)
        }

        fsHeat.onZoneSelected = { zone ->
            renderZoneInfo(zone)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )

        val zones = RideStorage.buildHeatmapHexZonesFromCards(cachedHeatmapCards, selectedHeatmapHour)
        fsHeat.ensureInitialized()
        fsHeat.onResume()
        fsHeat.setZones(zones, keepSelection = false)
        fsHeat.getSelectedZone()?.let { renderZoneInfo(it) }
        fsHeat.post { fsHeat.centerOnDriverOrZones() }

        dialog.setOnDismissListener {
            fsHeat.onPause()
        }

        dialog.show()
    }

    private fun normalizeSpSearch(input: String): String {
        val norm = Normalizer.normalize(input.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return norm.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun filteredSpRegionPresets(): List<SpRegionPreset> {
        val query = normalizeSpSearch(spRegionSearchQuery)
        return RideStorage.SP_REGION_PRESETS.filter { preset ->
            val zoneOk = selectedSpZoneFilter == "Todas" || preset.zone == selectedSpZoneFilter
            val queryOk = query.isEmpty() ||
                normalizeSpSearch(preset.name).contains(query) ||
                normalizeSpSearch(preset.zone).contains(query)
            zoneOk && queryOk
        }
    }

    private fun renderSpZoneFilterChips() {
        val zones = listOf("Todas", "Centro", "Zona Sul", "Zona Oeste", "Zona Norte", "Zona Leste", "Grande SP")
        val density = resources.displayMetrics.density
        binding.llSpZoneFilterChips.removeAllViews()
        for (zone in zones) {
            val active = selectedSpZoneFilter == zone
            val chip = Button(this).apply {
                text = zone
                isAllCaps = false
                textSize = 11f
                setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#CBD5E1"))
                backgroundTintList = ColorStateList.valueOf(
                    Color.parseColor(if (active) "#059669" else "#1E293B")
                )
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (30 * density).toInt()
                minHeight = (30 * density).toInt()
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                setOnClickListener {
                    selectedSpZoneFilter = zone
                    renderSpZoneFilterChips()
                    renderSpRegionChecklist()
                }
            }
            binding.llSpZoneFilterChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30 * density).toInt()
                ).apply { marginEnd = (6 * density).toInt() }
            )
        }
    }

    private fun updateSpRegionAccordionUi(selectedNames: List<String>, totalPresets: Int) {
        binding.llSpRegionExpandableBody.visibility = if (isSpRegionsExpanded) View.VISIBLE else View.GONE
        binding.tvSpRegionToggleChevron.text = if (isSpRegionsExpanded) "Recolher ▴" else "Selecionar ▾"
        binding.tvSpRegionListCount.text = "${selectedNames.size} / $totalPresets"
        binding.tvSpRegionToggleSubtitle.text = when {
            isSpRegionsExpanded -> "Marque ou desmarque bairros e toque em Salvar"
            selectedNames.isEmpty() -> "Toque para abrir a lista e selecionar bairros"
            selectedNames.size <= 3 -> "Selecionados: ${selectedNames.joinToString(", ")}"
            else -> "Selecionados: ${selectedNames.take(3).joinToString(", ")} +${selectedNames.size - 3}"
        }
    }

    private fun renderSpRegionChecklist() {
        val prevScrollY = binding.scrollTabCalor.scrollY
        val totalPresets = RideStorage.SP_REGION_PRESETS.size
        val activeNames = RideStorage.SP_REGION_PRESETS
            .filter { RideStorage.isSpRegionPresetSelected(it, selectedPreferredHexKeys) }
            .map { it.name }
        updateSpRegionAccordionUi(activeNames, totalPresets)

        val container = binding.llSpRegionChecklistContainer
        container.removeAllViews()
        if (!isSpRegionsExpanded) return

        val filtered = filteredSpRegionPresets()
        val density = resources.displayMetrics.density

        if (filtered.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Nenhuma região encontrada para \"$spRegionSearchQuery\"."
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding((8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt())
            }
            container.addView(emptyTv)
            return
        }

        for (preset in filtered) {
            val isCheckedNow = RideStorage.isSpRegionPresetSelected(preset, selectedPreferredHexKeys)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor(if (isCheckedNow) "#0D2E25" else "#0F172A"))
                setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
            }

            val cb = CheckBox(this).apply {
                text = "${preset.name}  (${preset.zone})"
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor(if (isCheckedNow) "#6EE7B7" else "#E2E8F0"))
                buttonTintList = ColorStateList.valueOf(
                    Color.parseColor(if (isCheckedNow) "#10B981" else "#64748B")
                )
                isChecked = isCheckedNow
                setOnCheckedChangeListener { _, checked ->
                    pushSpHexUndoSnapshot()
                    selectedPreferredHexKeys = RideStorage.toggleSpRegionPreset(
                        selectedPreferredHexKeys,
                        preset,
                        checked
                    )
                    updateHexToolbarUi()
                    binding.spHexPickerMapView.setState(
                        selectedHexGridMode,
                        selectedPreferredHexKeys,
                        selectedHexBrush,
                        selectedHexPaintAdd
                    )
                    RideStorage.saveSettings(this@MainActivity, collectSettingsFromUi())
                }
            }
            row.addView(
                cb,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            val jumpBtn = Button(this).apply {
                text = "Ver"
                isAllCaps = false
                textSize = 10.5f
                setTextColor(Color.parseColor("#CBD5E1"))
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (28 * density).toInt()
                minHeight = (28 * density).toInt()
                setPadding((9 * density).toInt(), 0, (9 * density).toInt(), 0)
                setOnClickListener {
                    binding.spHexPickerMapView.ensureInitialized()
                    binding.spHexPickerMapView.jumpTo(preset.lat, preset.lng, preset.defaultZoom)
                }
            }
            row.addView(
                jumpBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (28 * density).toInt()
                ).apply { marginStart = (6 * density).toInt() }
            )

            container.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (4 * density).toInt() }
            )
        }
        binding.scrollTabCalor.post {
            binding.scrollTabCalor.scrollTo(0, prevScrollY)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSpRegionChecklistControls() {
        renderSpZoneFilterChips()

        binding.layoutSpRegionToggleHeader.setOnClickListener {
            isSpRegionsExpanded = !isSpRegionsExpanded
            renderSpRegionChecklist()
            if (isSpRegionsExpanded) {
                val density = resources.displayMetrics.density
                binding.scrollTabCalor.post {
                    binding.scrollTabCalor.smoothScrollBy(0, (240 * density).toInt())
                }
            }
        }

        binding.etSpRegionSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                spRegionSearchQuery = s?.toString() ?: ""
                renderSpRegionChecklist()
            }
        })

        binding.btnSpRegionsSelectFiltered.setOnClickListener {
            val filtered = filteredSpRegionPresets()
            if (filtered.isEmpty()) return@setOnClickListener
            pushSpHexUndoSnapshot()
            selectedPreferredHexKeys = RideStorage.applySpRegionPresetsBatch(
                selectedPreferredHexKeys,
                filtered,
                select = true
            )
            updateHexToolbarUi()
            binding.spHexPickerMapView.setState(
                selectedHexGridMode,
                selectedPreferredHexKeys,
                selectedHexBrush,
                selectedHexPaintAdd
            )
            RideStorage.saveSettings(this, collectSettingsFromUi())
            Toast.makeText(this, "${filtered.size} regiões marcadas em verde", Toast.LENGTH_SHORT).show()
        }

        binding.btnSpRegionsClearFiltered.setOnClickListener {
            val filtered = filteredSpRegionPresets()
            if (filtered.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Desmarcar regiões visíveis")
                .setMessage("Deseja desmarcar as ${filtered.size} regiões exibidas no filtro atual?")
                .setPositiveButton("Desmarcar") { _, _ ->
                    pushSpHexUndoSnapshot()
                    selectedPreferredHexKeys = RideStorage.applySpRegionPresetsBatch(
                        selectedPreferredHexKeys,
                        filtered,
                        select = false
                    )
                    updateHexToolbarUi()
                    binding.spHexPickerMapView.setState(
                        selectedHexGridMode,
                        selectedPreferredHexKeys,
                        selectedHexBrush,
                        selectedHexPaintAdd
                    )
                    RideStorage.saveSettings(this, collectSettingsFromUi())
                    Toast.makeText(this, "Regiões da lista desmarcadas", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        binding.btnSaveSpRegions.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            binding.spHexPickerMapView.setState(
                selectedHexGridMode,
                selectedPreferredHexKeys,
                selectedHexBrush,
                selectedHexPaintAdd
            )
            val activeAreas = updated.preferredHexKeys.count { !RideStorage.isSpHexExclusion(it) }
            val activePresets = RideStorage.SP_REGION_PRESETS.count {
                RideStorage.isSpRegionPresetSelected(it, updated.preferredHexKeys)
            }
            val msg = if (activeAreas == 0) {
                "Lista salva: nenhuma região marcada no momento."
            } else {
                "Regiões salvas! $activePresets bairros/regiões ($activeAreas hexágonos verdes)."
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }

        renderSpRegionChecklist()
    }

    private fun formatCompactDecimal(value: Double): String {
        val raw = String.format(Locale("pt", "BR"), "%.2f", value)
        return raw.replace(",00", "").let {
            if (it.contains(",") && it.endsWith("0")) it.dropLast(1) else it
        }
    }

    private fun selectKpiPeriod(period: String) {
        selectedKpiPeriod = period
        updateKpiPeriodButtons()
        renderSummaryKpis(cachedCards)
    }

    private fun updateKpiPeriodButtons() {
        styleSegmented(binding.btnKpiPeriodToday, selectedKpiPeriod == "TODAY")
        styleSegmented(binding.btnKpiPeriodYesterday, selectedKpiPeriod == "YESTERDAY")
        styleSegmented(binding.btnKpiPeriod7d, selectedKpiPeriod == "7D")
        styleSegmented(binding.btnKpiPeriodAll, selectedKpiPeriod == "ALL")
    }

    private fun syncActiveVehicleFieldsToCache() {
        when (selectedVehicleType) {
            DriverSettings.VEHICLE_ELECTRIC -> {
                cachedElectricityPriceKwh = parseBrazilianNumber(binding.etFuelPrice.text.toString(), cachedElectricityPriceKwh).coerceAtLeast(0.0)
                cachedElectricKmPerKwh = parseBrazilianNumber(binding.etConsumptionKmL.text.toString(), cachedElectricKmPerKwh).coerceAtLeast(0.5)
                cachedElectricMaint = parseBrazilianNumber(binding.etMaintenancePerKm.text.toString(), cachedElectricMaint).coerceAtLeast(0.0)
            }
            DriverSettings.VEHICLE_HYBRID -> {
                cachedFuelPricePerLiter = parseBrazilianNumber(binding.etFuelPrice.text.toString(), cachedFuelPricePerLiter).coerceAtLeast(0.0)
                cachedHybridKmPerL = parseBrazilianNumber(binding.etConsumptionKmL.text.toString(), cachedHybridKmPerL).coerceAtLeast(0.5)
                cachedHybridMaint = parseBrazilianNumber(binding.etMaintenancePerKm.text.toString(), cachedHybridMaint).coerceAtLeast(0.0)
                cachedHybridElecSharePct = (binding.etHybridElectricShare.text.toString().toIntOrNull() ?: cachedHybridElecSharePct).coerceIn(0, 100)
                cachedElectricityPriceKwh = parseBrazilianNumber(binding.etHybridKwhPrice.text.toString(), cachedElectricityPriceKwh).coerceAtLeast(0.0)
                cachedElectricKmPerKwh = parseBrazilianNumber(binding.etHybridElecEff.text.toString(), cachedElectricKmPerKwh).coerceAtLeast(0.5)
            }
            else -> {
                cachedFuelPricePerLiter = parseBrazilianNumber(binding.etFuelPrice.text.toString(), cachedFuelPricePerLiter).coerceAtLeast(0.0)
                cachedCombustionKmPerL = parseBrazilianNumber(binding.etConsumptionKmL.text.toString(), cachedCombustionKmPerL).coerceAtLeast(0.5)
                cachedCombustionMaint = parseBrazilianNumber(binding.etMaintenancePerKm.text.toString(), cachedCombustionMaint).coerceAtLeast(0.0)
            }
        }
    }

    private fun applyVehicleInputsForType(type: String) {
        isProgrammaticVehicleFill = true
        try {
            when (RideCalculator.normalizeVehicleType(type)) {
                DriverSettings.VEHICLE_ELECTRIC -> {
                    binding.tvFuelPriceLabel.text = "Energia (R$/kWh)"
                    binding.tvConsumptionLabel.text = "Eficiência (km/kWh)"
                    binding.tvMaintenanceLabel.text = "Manutenção\n(R$/km)"
                    binding.etFuelPrice.hint = "0,85"
                    binding.etConsumptionKmL.hint = "6,8"
                    binding.etMaintenancePerKm.hint = "0,07"
                    binding.etFuelPrice.setText(formatCompactDecimal(cachedElectricityPriceKwh))
                    binding.etConsumptionKmL.setText(formatCompactDecimal(cachedElectricKmPerKwh))
                    binding.etMaintenancePerKm.setText(formatCompactDecimal(cachedElectricMaint))
                    binding.llHybridPhevRow.visibility = View.GONE
                }
                DriverSettings.VEHICLE_HYBRID -> {
                    binding.tvFuelPriceLabel.text = "Combustível (R$/L)"
                    binding.tvConsumptionLabel.text = "Consumo (km/L)"
                    binding.tvMaintenanceLabel.text = "Manutenção\n(R$/km)"
                    binding.etFuelPrice.hint = "5,89"
                    binding.etConsumptionKmL.hint = "18,5"
                    binding.etMaintenancePerKm.hint = "0,11"
                    binding.etFuelPrice.setText(formatCompactDecimal(cachedFuelPricePerLiter))
                    binding.etConsumptionKmL.setText(formatCompactDecimal(cachedHybridKmPerL))
                    binding.etMaintenancePerKm.setText(formatCompactDecimal(cachedHybridMaint))
                    binding.etHybridElectricShare.setText(cachedHybridElecSharePct.toString())
                    binding.etHybridKwhPrice.setText(formatCompactDecimal(cachedElectricityPriceKwh))
                    binding.etHybridElecEff.setText(formatCompactDecimal(cachedElectricKmPerKwh))
                    binding.llHybridPhevRow.visibility = View.VISIBLE
                }
                else -> {
                    binding.tvFuelPriceLabel.text = "Combustível (R$/L)"
                    binding.tvConsumptionLabel.text = "Consumo (km/L)"
                    binding.tvMaintenanceLabel.text = "Manutenção\n(R$/km)"
                    binding.etFuelPrice.hint = "5,89"
                    binding.etConsumptionKmL.hint = "11,5"
                    binding.etMaintenancePerKm.hint = "0,14"
                    binding.etFuelPrice.setText(formatCompactDecimal(cachedFuelPricePerLiter))
                    binding.etConsumptionKmL.setText(formatCompactDecimal(cachedCombustionKmPerL))
                    binding.etMaintenancePerKm.setText(formatCompactDecimal(cachedCombustionMaint))
                    binding.llHybridPhevRow.visibility = View.GONE
                }
            }
        } finally {
            isProgrammaticVehicleFill = false
        }
    }

    private fun updateVehicleTypeButtons() {
        styleSegmented(binding.btnVehicleCombustion, selectedVehicleType == DriverSettings.VEHICLE_COMBUSTION)
        styleSegmented(binding.btnVehicleHybrid, selectedVehicleType == DriverSettings.VEHICLE_HYBRID)
        styleSegmented(binding.btnVehicleElectric, selectedVehicleType == DriverSettings.VEHICLE_ELECTRIC)
    }

    private fun switchVehicleType(nextType: String) {
        val normalized = RideCalculator.normalizeVehicleType(nextType)
        if (normalized == selectedVehicleType) return
        syncActiveVehicleFieldsToCache()
        selectedVehicleType = normalized
        applyVehicleInputsForType(normalized)
        updateVehicleTypeButtons()
        updateComputedCostPerKmLabel()
        RideStorage.saveSettings(this, collectSettingsFromUi())
        refreshHistoryAndHeatmap()
    }

    private fun updateComputedCostPerKmLabel() {
        syncActiveVehicleFieldsToCache()
        val energyKm = RideCalculator.vehicleEnergyCostPerKm(
            vehicleType = selectedVehicleType,
            fuelPricePerLiter = cachedFuelPricePerLiter,
            consumptionKmPerLiter = cachedCombustionKmPerL,
            hybridConsumptionKmPerLiter = cachedHybridKmPerL,
            hybridElectricSharePct = cachedHybridElecSharePct,
            electricityPricePerKwh = cachedElectricityPriceKwh,
            electricEfficiencyKmPerKwh = cachedElectricKmPerKwh
        )
        val maintKm = when (selectedVehicleType) {
            DriverSettings.VEHICLE_ELECTRIC -> cachedElectricMaint
            DriverSettings.VEHICLE_HYBRID -> cachedHybridMaint
            else -> cachedCombustionMaint
        }
        val total = RideCalculator.computeVehicleCostPerKm(
            vehicleType = selectedVehicleType,
            fuelPricePerLiter = cachedFuelPricePerLiter,
            consumptionKmPerLiter = cachedCombustionKmPerL,
            maintenancePerKm = cachedCombustionMaint,
            hybridConsumptionKmPerLiter = cachedHybridKmPerL,
            hybridMaintenancePerKm = cachedHybridMaint,
            hybridElectricSharePct = cachedHybridElecSharePct,
            electricityPricePerKwh = cachedElectricityPriceKwh,
            electricEfficiencyKmPerKwh = cachedElectricKmPerKwh,
            electricMaintenancePerKm = cachedElectricMaint
        )
        binding.tvComputedCostPerKm.text = "${RideCalculator.formatBRL(total)}/km"
        val typeTag = when (selectedVehicleType) {
            DriverSettings.VEHICLE_ELECTRIC -> {
                val kwh100 = 100.0 / cachedElectricKmPerKwh.coerceAtLeast(0.5)
                String.format(Locale("pt", "BR"), "Elétrico (≈%.1f kWh/100km)", kwh100)
            }
            DriverSettings.VEHICLE_HYBRID -> {
                if (cachedHybridElecSharePct > 0) "Híbrido PHEV (${cachedHybridElecSharePct}% elét.)"
                else "Híbrido (HEV)"
            }
            else -> "Combustão"
        }
        val energyWord = if (selectedVehicleType == DriverSettings.VEHICLE_ELECTRIC) "Energia" else if (selectedVehicleType == DriverSettings.VEHICLE_HYBRID && cachedHybridElecSharePct > 0) "Misto" else "Combustível"
        binding.tvVehicleCostFormula.text = "$typeTag · $energyWord ${RideCalculator.formatBRL(energyKm)}/km + Manut. ${RideCalculator.formatBRL(maintKm)}/km"
    }

    private fun setupCostBreakdownWatchers() {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticVehicleFill) {
                    updateComputedCostPerKmLabel()
                }
            }
        }
        binding.etFuelPrice.addTextChangedListener(watcher)
        binding.etConsumptionKmL.addTextChangedListener(watcher)
        binding.etMaintenancePerKm.addTextChangedListener(watcher)
        binding.etHybridElectricShare.addTextChangedListener(watcher)
        binding.etHybridKwhPrice.addTextChangedListener(watcher)
        binding.etHybridElecEff.addTextChangedListener(watcher)
    }

    private fun loadCurrentSettings() {
        val s = RideStorage.loadSettings(this)
        selectedEvaluateOn = if (s.evaluateOn == "net") "net" else "gross"
        selectedVehicleType = RideCalculator.normalizeVehicleType(s.vehicleType)
        cachedFuelPricePerLiter = s.fuelPricePerLiter
        cachedCombustionKmPerL = s.consumptionKmPerLiter
        cachedCombustionMaint = s.maintenancePerKm
        cachedHybridKmPerL = s.hybridConsumptionKmPerLiter
        cachedHybridMaint = s.hybridMaintenancePerKm
        cachedHybridElecSharePct = s.hybridElectricSharePct.coerceIn(0, 100)
        cachedElectricityPriceKwh = s.electricityPricePerKwh
        cachedElectricKmPerKwh = s.electricEfficiencyKmPerKwh
        cachedElectricMaint = s.electricMaintenancePerKm

        binding.etMinPerKm.setText(formatCompactDecimal(s.minPerKmGreen))
        binding.etMinPerKmYellow.setText(formatCompactDecimal(s.minPerKmYellow))
        binding.etMinPerHour.setText(formatCompactDecimal(s.minPerHourGreen))
        binding.etMinPerHourYellow.setText(formatCompactDecimal(s.minPerHourYellow))
        applyVehicleInputsForType(selectedVehicleType)
        updateEvalModeButtons()
        updateVehicleTypeButtons()
        updateKpiPeriodButtons()
        updateComputedCostPerKmLabel()

        selectedClickerEnabled = s.clickerEnabled
        selectedClickerTargetPkg = s.clickerTargetPackage
        selectedClickerMode = s.clickerMode
        selectedIntervalSec = s.intervalSec.coerceIn(1, 20)
        selectedPauseSec = s.pauseOnRideSec.coerceIn(5, 30)

        binding.seekIntervalSec.progress = (selectedIntervalSec - 1).coerceIn(0, 19)
        binding.tvIntervalSecValue.text = "${selectedIntervalSec}s"
        binding.seekPauseSec.progress = (selectedPauseSec - 5).coerceIn(0, 25)
        binding.tvPauseSecValue.text = "${selectedPauseSec}s"
        binding.tvClickerSubtitle.text = "Pausa automática de ${selectedPauseSec}s sempre que uma corrida aparecer."
        binding.etPauseOnTouchSec.setText(s.clickerPauseOnTouchSec.coerceIn(0, 120).toString())

        updateClickerToggleButton()
        updateClickerTargetButtons()
        updateClickerModeButtons()
        updateHistoryFilterButtons()

        selectedStopMode = if (s.clickerStopMode == "cycles") "cycles" else "infinite"
        binding.etTapDurationMs.setText(((s.clickerTapDurationMs / 1000L).coerceIn(1L, 10L)).toString())
        binding.etSwipeDurationMs.setText(((s.clickerSwipeDurationMs / 1000L).coerceIn(1L, 10L)).toString())
        binding.etStepDelayMs.setText(((s.clickerStepDelayMs / 1000L).coerceIn(1L, 30L)).toString())
        binding.etLoopDelayMs.setText(((s.clickerLoopDelayMs / 1000L).coerceIn(1L, 60L)).toString())
        binding.etMaxCycles.setText(s.clickerMaxCycles.toString())
        updateStopModeButtons()
        updateClickerStepsSummary(s.clickerSteps)
        updateFloatingBarButtonLabel()

        suppressAutoAcceptDialog = true
        binding.switchVoiceReadEnabled.isChecked = s.voiceReadEnabled
        selectedVoiceGender = if (s.voiceGender == "male") "male" else "female"
        selectedVoiceName = s.voiceName
        selectedVoiceStyle = s.voiceStyle
        selectedVoicePitchPct = s.voicePitchPct.coerceIn(70, 130)
        updateVoiceGenderButtons()
        suppressVoicePickerEvents = true
        val styleIdx = RideVoiceSpeaker.VOICE_STYLES.indexOfFirst { it.first == selectedVoiceStyle }.coerceAtLeast(0)
        binding.spinnerVoiceStyle.setSelection(styleIdx, false)
        syncTtsVoiceSpinnerSelection()
        binding.seekVoicePitch.progress = (selectedVoicePitchPct - 70).coerceIn(0, 60)
        updateVoicePitchLabel(selectedVoicePitchPct)
        suppressVoicePickerEvents = false
        binding.cbReadUber.isChecked = s.readUberEnabled
        binding.cbRead99.isChecked = s.read99Enabled
        binding.cbReadInDrive.isChecked = s.readInDriveEnabled

        val posIdx = when (s.popupPosition) {
            PopupPosition.LEFT -> 0
            PopupPosition.CENTER -> 1
            PopupPosition.RIGHT -> 2
        }
        lastSavedPopupPosIdx = posIdx
        binding.spinnerPopupPosition.setSelection(posIdx, false)

        val nightIdx = when (s.popupNightMode) {
            "on" -> 1
            "off" -> 2
            else -> 0
        }
        lastSavedNightModeIdx = nightIdx
        binding.spinnerPopupNightMode.setSelection(nightIdx, false)

        suppressGoingHomeChange = true
        binding.switchGoingHomeEnabled.isChecked = s.goingHomeEnabled
        binding.etGoingHomeAddress.setText(s.goingHomeAddress)
        cachedGoingHomeLat = s.goingHomeLat
        cachedGoingHomeLng = s.goingHomeLng
        binding.cbGoingHomeVoice.isChecked = s.goingHomeVoiceEnabled
        binding.cbGoingHomeAutoAccept.isChecked = s.goingHomeAutoAccept
        suppressGoingHomeChange = false
        updateGoingHomeStatusLabel(s)

        binding.switchAutoAcceptEnabled.isChecked = s.autoAcceptEnabled
        binding.switchClicadorAutoAccept.isChecked = s.autoAcceptEnabled
        binding.etAutoAcceptMinKm.setText(formatCompactDecimal(s.autoAcceptMinPerKm))
        binding.etAutoAcceptMinHour.setText(formatCompactDecimal(s.autoAcceptMinPerHour))
        binding.etAutoAcceptMinFare.setText(formatCompactDecimal(s.autoAcceptMinFare))
        binding.etAutoAcceptMinRating.setText(formatCompactDecimal(s.autoAcceptMinRating))
        binding.cbAutoAcceptRequireRegion.isChecked = s.autoAcceptRequireRegion
        binding.cbAutoAcceptBlockStops.isChecked = s.autoAcceptBlockStops
        binding.cbAutoAcceptBlockCash.isChecked = s.autoAcceptBlockCash
        binding.cbAutoAcceptBlockOutOfSp.isChecked = s.autoAcceptBlockOutOfSp
        binding.cbAutoAcceptBlockLongTrip.isChecked = s.autoAcceptBlockLongTrip
        binding.etMaxTripDistanceKm.setText(if (s.maxTripDistanceKm > 0.0) formatCompactDecimal(s.maxTripDistanceKm) else "0")
        binding.etMaxTripTimeMin.setText(s.maxTripTimeMin.coerceAtLeast(0).toString())
        binding.cbAutoAcceptUber.isChecked = s.autoAcceptUber
        binding.cbAutoAccept99.isChecked = s.autoAccept99
        binding.cbAutoAcceptInDrive.isChecked = s.autoAcceptInDrive
        binding.cbClicadorAutoAcceptUber.isChecked = s.autoAcceptUber
        binding.cbClicadorAutoAccept99.isChecked = s.autoAccept99
        binding.cbClicadorAutoAcceptInDrive.isChecked = s.autoAcceptInDrive
        binding.cbAutoAcceptScheduleEnabled.isChecked = s.autoAcceptScheduleEnabled
        binding.cbAutoAcceptScheduleRegionOnly.isChecked = s.autoAcceptScheduleRegionOnly
        selectedAutoAcceptStartHour = s.autoAcceptStartHour.coerceIn(0, 23)
        selectedAutoAcceptStartMinute = s.autoAcceptStartMinute.coerceIn(0, 59)
        selectedAutoAcceptEndHour = s.autoAcceptEndHour.coerceIn(0, 23)
        selectedAutoAcceptEndMinute = s.autoAcceptEndMinute.coerceIn(0, 59)
        updateAutoAcceptScheduleButtons()
        suppressAutoAcceptDialog = false
        updateAutoAcceptAppsStatus()
        val regionModeIdx = when (s.autoAcceptRegionMode) {
            "origin" -> 1
            "dest" -> 2
            "both" -> 3
            else -> 0 // "either" (Dentro OU levando para a região)
        }
        binding.spinnerAutoAcceptRegionMode.setSelection(regionModeIdx)
        selectedHexGridMode = if (s.preferredHexGridMode == "auto" || s.preferredHexGridMode in RideStorage.HEX_TIERS_FINE_TO_COARSE) {
            s.preferredHexGridMode
        } else {
            "auto"
        }
        selectedPreferredHexKeys = s.preferredHexKeys
        updateHexToolbarUi()

        suppressRiskAreaChange = true
        binding.switchRiskAlertEnabled.isChecked = s.riskAreaAlertEnabled
        val riskModeIdx = when (s.riskAlertMode) {
            "origin" -> 1
            "dest" -> 2
            else -> 0
        }
        binding.spinnerRiskAlertMode.setSelection(riskModeIdx)
        suppressRiskAreaChange = false
        selectedRiskHexGridMode = if (s.riskHexGridMode == "auto" || s.riskHexGridMode in RideStorage.HEX_TIERS_FINE_TO_COARSE) {
            s.riskHexGridMode
        } else {
            "auto"
        }
        selectedRiskHexKeys = s.riskHexKeys
        updateRiskHexToolbarUi()

        suppressRadarChange = true
        binding.switchRadarAlertEnabled.isChecked = s.radarAlertEnabled
        binding.switchSpeedometerEnabled.isChecked = s.speedometerEnabled
        binding.cbRadarPopupEnabled.isChecked = s.radarPopupEnabled
        binding.cbRadarVoiceEnabled.isChecked = s.radarVoiceEnabled
        binding.cbRadarOnlyAboveLimit.isChecked = s.radarOnlyAboveLimit
        binding.cbRadarOverLimitBeep.isChecked = s.radarOverLimitBeepEnabled
        binding.cbRadarUpdateReminder.isChecked = s.radarUpdateReminderEnabled
        val radarDistIdx = when (s.radarAlertDistanceMeters) {
            300 -> 0
            500 -> 2
            600 -> 3
            else -> 1
        }
        lastSavedRadarDistIdx = radarDistIdx
        binding.spinnerRadarDistance.setSelection(radarDistIdx, false)
        suppressRadarChange = false
        updateRadarStatusLabel()

        suppressRodizioChange = true
        binding.switchRodizioAlertEnabled.isChecked = s.rodizioAlertEnabled
        binding.spinnerRodizioPlateDigit.setSelection(s.rodizioPlateLastDigit.coerceIn(0, 9), false)
        val rodizioIntervalIdx = when (s.rodizioVoiceIntervalMin) {
            15 -> 0
            60 -> 2
            120 -> 3
            -1 -> 4
            0 -> 5
            else -> 1
        }
        binding.spinnerRodizioVoiceInterval.setSelection(rodizioIntervalIdx, false)
        suppressRodizioChange = false
        updateRodizioStatusLabel(s)
    }

    private fun collectSettingsFromUi(): DriverSettings {
        val current = RideStorage.loadSettings(this)
        syncActiveVehicleFieldsToCache()
        val pos = when (binding.spinnerPopupPosition.selectedItemPosition) {
            1 -> PopupPosition.CENTER
            2 -> PopupPosition.RIGHT
            else -> PopupPosition.LEFT
        }
        val nightMode = when (binding.spinnerPopupNightMode.selectedItemPosition) {
            1 -> "on"
            2 -> "off"
            else -> "auto"
        }
        val homeAddr = binding.etGoingHomeAddress.text.toString().trim()
        val homeAddrChanged = !homeAddr.equals(current.goingHomeAddress.trim(), ignoreCase = true)
        val effectiveHomeLat = if (homeAddr.isBlank()) 0.0 else if (homeAddrChanged) 0.0 else cachedGoingHomeLat
        val effectiveHomeLng = if (homeAddr.isBlank()) 0.0 else if (homeAddrChanged) 0.0 else cachedGoingHomeLng
        val minKmGreen = parseBrazilianNumber(binding.etMinPerKm.text.toString(), 2.0)
        val minKmYellowRaw = parseBrazilianNumber(binding.etMinPerKmYellow.text.toString(), 1.5)
        val minHourGreen = parseBrazilianNumber(binding.etMinPerHour.text.toString(), 45.0)
        val minHourYellowRaw = parseBrazilianNumber(binding.etMinPerHourYellow.text.toString(), 32.0)
        val computedCost = RideCalculator.computeVehicleCostPerKm(
            vehicleType = selectedVehicleType,
            fuelPricePerLiter = cachedFuelPricePerLiter,
            consumptionKmPerLiter = cachedCombustionKmPerL,
            maintenancePerKm = cachedCombustionMaint,
            hybridConsumptionKmPerLiter = cachedHybridKmPerL,
            hybridMaintenancePerKm = cachedHybridMaint,
            hybridElectricSharePct = cachedHybridElecSharePct,
            electricityPricePerKwh = cachedElectricityPriceKwh,
            electricEfficiencyKmPerKwh = cachedElectricKmPerKwh,
            electricMaintenancePerKm = cachedElectricMaint
        )

        return current.copy(
            minPerKmGreen = minKmGreen,
            minPerKmYellow = minOf(minKmYellowRaw, minKmGreen),
            minPerHourGreen = minHourGreen,
            minPerHourYellow = minOf(minHourYellowRaw, minHourGreen),
            costPerKm = computedCost,
            fuelPricePerLiter = cachedFuelPricePerLiter,
            consumptionKmPerLiter = cachedCombustionKmPerL,
            maintenancePerKm = cachedCombustionMaint,
            vehicleType = selectedVehicleType,
            hybridConsumptionKmPerLiter = cachedHybridKmPerL,
            hybridMaintenancePerKm = cachedHybridMaint,
            hybridElectricSharePct = cachedHybridElecSharePct,
            electricityPricePerKwh = cachedElectricityPriceKwh,
            electricEfficiencyKmPerKwh = cachedElectricKmPerKwh,
            electricMaintenancePerKm = cachedElectricMaint,
            intervalSec = selectedIntervalSec.coerceIn(1, 20),
            pauseOnRideSec = selectedPauseSec.coerceIn(5, 30),
            clickerPauseOnTouchSec = binding.etPauseOnTouchSec.text.toString().toIntOrNull()?.coerceIn(0, 120) ?: 10,
            clickerEnabled = selectedClickerEnabled,
            clickerTargetPackage = selectedClickerTargetPkg,
            clickerMode = selectedClickerMode,
            popupPosition = pos,
            popupNightMode = nightMode,
            goingHomeEnabled = binding.switchGoingHomeEnabled.isChecked,
            goingHomeAddress = homeAddr,
            goingHomeLat = effectiveHomeLat,
            goingHomeLng = effectiveHomeLng,
            goingHomeVoiceEnabled = binding.cbGoingHomeVoice.isChecked,
            goingHomeAutoAccept = binding.cbGoingHomeAutoAccept.isChecked,
            voiceReadEnabled = binding.switchVoiceReadEnabled.isChecked,
            voiceGender = if (selectedVoiceGender == "male") "male" else "female",
            voiceName = selectedVoiceName.trim(),
            voiceStyle = selectedVoiceStyle,
            voicePitchPct = selectedVoicePitchPct.coerceIn(70, 130),
            pushHeadsUpEnabled = false,
            readUberEnabled = binding.cbReadUber.isChecked,
            read99Enabled = binding.cbRead99.isChecked,
            readInDriveEnabled = binding.cbReadInDrive.isChecked,
            evaluateOn = if (selectedEvaluateOn == "net") "net" else "gross",
            clickerTapDurationMs = (binding.etTapDurationMs.text.toString().toLongOrNull()?.coerceIn(1L, 10L) ?: 1L) * 1000L,
            clickerSwipeDurationMs = (binding.etSwipeDurationMs.text.toString().toLongOrNull()?.coerceIn(1L, 10L) ?: 1L) * 1000L,
            clickerStepDelayMs = (binding.etStepDelayMs.text.toString().toLongOrNull()?.coerceIn(1L, 30L) ?: 1L) * 1000L,
            clickerLoopDelayMs = (binding.etLoopDelayMs.text.toString().toLongOrNull()?.coerceIn(1L, 60L) ?: 2L) * 1000L,
            clickerStopMode = if (selectedStopMode == "cycles") "cycles" else "infinite",
            clickerMaxCycles = binding.etMaxCycles.text.toString().toIntOrNull()?.coerceIn(1, 9999) ?: 50,
            autoAcceptEnabled = binding.switchAutoAcceptEnabled.isChecked,
            autoAcceptMinPerKm = parseBrazilianNumber(binding.etAutoAcceptMinKm.text.toString(), 2.50).coerceIn(0.5, 25.0),
            autoAcceptMinPerHour = parseBrazilianNumber(binding.etAutoAcceptMinHour.text.toString(), 60.0).coerceIn(10.0, 500.0),
            autoAcceptMinFare = parseBrazilianNumber(binding.etAutoAcceptMinFare.text.toString(), 15.0).coerceIn(3.0, 500.0),
            autoAcceptMinRating = parseBrazilianNumber(binding.etAutoAcceptMinRating.text.toString(), 4.70).coerceIn(3.0, 5.0),
            autoAcceptRequireRegion = binding.cbAutoAcceptRequireRegion.isChecked,
            autoAcceptBlockStops = binding.cbAutoAcceptBlockStops.isChecked,
            autoAcceptBlockCash = binding.cbAutoAcceptBlockCash.isChecked,
            autoAcceptBlockOutOfSp = binding.cbAutoAcceptBlockOutOfSp.isChecked,
            autoAcceptBlockLongTrip = binding.cbAutoAcceptBlockLongTrip.isChecked,
            maxTripDistanceKm = parseBrazilianNumber(binding.etMaxTripDistanceKm.text.toString(), 0.0).coerceIn(0.0, 500.0),
            maxTripTimeMin = binding.etMaxTripTimeMin.text.toString().trim().toIntOrNull()?.coerceIn(0, 600) ?: 0,
            autoAcceptRegionMode = when (binding.spinnerAutoAcceptRegionMode.selectedItemPosition) {
                1 -> "origin"
                2 -> "dest"
                3 -> "both"
                else -> "either"
            },
            autoAcceptUber = binding.cbAutoAcceptUber.isChecked,
            autoAccept99 = binding.cbAutoAccept99.isChecked,
            autoAcceptInDrive = binding.cbAutoAcceptInDrive.isChecked,
            autoAcceptScheduleEnabled = binding.cbAutoAcceptScheduleEnabled.isChecked,
            autoAcceptStartHour = selectedAutoAcceptStartHour.coerceIn(0, 23),
            autoAcceptStartMinute = selectedAutoAcceptStartMinute.coerceIn(0, 59),
            autoAcceptEndHour = selectedAutoAcceptEndHour.coerceIn(0, 23),
            autoAcceptEndMinute = selectedAutoAcceptEndMinute.coerceIn(0, 59),
            autoAcceptScheduleRegionOnly = binding.cbAutoAcceptScheduleRegionOnly.isChecked,
            preferredHexGridMode = selectedHexGridMode,
            preferredHexKeys = selectedPreferredHexKeys,
            riskAreaAlertEnabled = binding.switchRiskAlertEnabled.isChecked,
            riskAlertMode = when (binding.spinnerRiskAlertMode.selectedItemPosition) {
                1 -> "origin"
                2 -> "dest"
                else -> "either"
            },
            riskHexGridMode = selectedRiskHexGridMode,
            riskHexKeys = selectedRiskHexKeys,
            radarAlertEnabled = binding.switchRadarAlertEnabled.isChecked,
            radarAlertDistanceMeters = when (binding.spinnerRadarDistance.selectedItemPosition) {
                0 -> 300
                2 -> 500
                3 -> 600
                else -> 400
            },
            radarPopupEnabled = binding.cbRadarPopupEnabled.isChecked,
            radarVoiceEnabled = binding.cbRadarVoiceEnabled.isChecked,
            radarOnlyAboveLimit = binding.cbRadarOnlyAboveLimit.isChecked,
            radarUpdateReminderEnabled = binding.cbRadarUpdateReminder.isChecked,
            radarOverLimitBeepEnabled = binding.cbRadarOverLimitBeep.isChecked,
            speedometerEnabled = binding.switchSpeedometerEnabled.isChecked,
            rodizioAlertEnabled = binding.switchRodizioAlertEnabled.isChecked,
            rodizioPlateLastDigit = binding.spinnerRodizioPlateDigit.selectedItemPosition.coerceIn(0, 9),
            rodizioVoiceIntervalMin = when (binding.spinnerRodizioVoiceInterval.selectedItemPosition) {
                0 -> 15
                2 -> 60
                3 -> 120
                4 -> -1
                5 -> 0
                else -> 30
            }
        )
    }

    private fun updateGoingHomeStatusLabel(settings: DriverSettings) {
        val label = when {
            settings.goingHomeAddress.isBlank() -> {
                binding.tvGoingHomeStatus.setTextColor(Color.parseColor("#94A3B8"))
                "Digite seu endereço ou toque em Usar GPS"
            }
            RideStorage.hasValidGoingHomeCoords(settings) -> {
                binding.tvGoingHomeStatus.setTextColor(Color.parseColor("#5EEAD4"))
                val state = if (settings.goingHomeEnabled) "Ativo" else "Pronto (desativado)"
                "$state · Localização confirmada ✓"
            }
            else -> {
                binding.tvGoingHomeStatus.setTextColor(Color.parseColor("#FCD34D"))
                "Buscando coordenadas do endereço..."
            }
        }
        binding.tvGoingHomeStatus.text = label
    }

    private fun geocodeGoingHomeAddressAsync(rawAddress: String) {
        val cleaned = rawAddress.trim()
        if (cleaned.length < 4) return
        val lower = cleaned.lowercase(Locale.ROOT)
        val query = if (lower.contains("são paulo") || lower.contains("sao paulo") || lower.contains("brasil")) {
            cleaned
        } else {
            "$cleaned, São Paulo - SP, Brasil"
        }
        bgUiExecutor.execute {
            val coords: Pair<Double, Double>? = try {
                @Suppress("DEPRECATION")
                val hits = Geocoder(applicationContext, Locale("pt", "BR")).getFromLocationName(query, 1)
                val first = hits?.firstOrNull()
                if (first != null) first.latitude to first.longitude else null
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val latest = RideStorage.loadSettings(this)
                if (!latest.goingHomeAddress.trim().equals(cleaned, ignoreCase = true)) return@runOnUiThread
                if (coords != null) {
                    cachedGoingHomeLat = coords.first
                    cachedGoingHomeLng = coords.second
                    val updated = latest.copy(goingHomeLat = coords.first, goingHomeLng = coords.second)
                    RideStorage.saveSettings(this, updated)
                    updateGoingHomeStatusLabel(updated)
                } else {
                    binding.tvGoingHomeStatus.setTextColor(Color.parseColor("#FDA4AF"))
                    binding.tvGoingHomeStatus.text = "Endereço não encontrado — tente incluir bairro ou use o GPS"
                }
            }
        }
    }

    private fun updateRodizioStatusLabel(settings: DriverSettings = RideStorage.loadSettings(this)) {
        val statusText = SpRodizioHelper.buildStatusSummary(settings)
        binding.tvRodizioStatus.text = statusText
        val timeStatus = SpRodizioHelper.getTimeStatus(settings)
        binding.tvRodizioStatus.setTextColor(
            Color.parseColor(
                when {
                    !settings.rodizioAlertEnabled -> "#94A3B8"
                    timeStatus == RodizioStatus.ACTIVE -> "#FCA5A5"
                    timeStatus == RodizioStatus.UPCOMING -> "#FDE047"
                    SpRodizioHelper.isPlateRestrictedToday(settings.rodizioPlateLastDigit) -> "#FBBF24"
                    else -> "#6EE7B7"
                }
            )
        )
    }

    private fun updateRadarStatusLabel() {
        val locOk = RadarMonitorController.hasLocationPermission(this)
        val summary = FixedRadarManager.buildStatusSummary(this)
        binding.tvRadarCacheStatus.text = if (!locOk) {
            "GPS não liberado — toque no botão acima para permitir"
        } else {
            summary
        }
        val ignoredCount = FixedRadarManager.getIgnoredRadarCount(this)
        binding.btnRadarRestoreIgnored.text = if (ignoredCount > 0) {
            "Restaurar radares negados ($ignoredCount)"
        } else {
            "Restaurar radares negados"
        }
        binding.btnRadarRestoreIgnored.alpha = if (ignoredCount > 0) 1.0f else 0.65f
    }

    private fun triggerRegionalRadarSync(force: Boolean) {
        val loc = RadarMonitorController.getLastKnownLocation(this)
        if (loc == null) {
            Toast.makeText(this, "Aguardando sinal de GPS para buscar radares da sua região...", Toast.LENGTH_SHORT).show()
            updateRadarStatusLabel()
            return
        }
        binding.tvRadarCacheStatus.text = "Baixando radares fixos da sua região..."
        FixedRadarManager.syncFromOsmIfNeeded(this, loc.latitude, loc.longitude, force = force) { ok, msg ->
            runOnUiThread {
                updateRadarStatusLabel()
                if (force) {
                    Toast.makeText(
                        this,
                        if (ok) "Radares atualizados: $msg" else msg,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun maybeShowRadarUpdateReminderDialog() {
        if (radarUpdateDialogShownThisSession || isFinishing || isDestroyed) return
        val s = RideStorage.loadSettings(this)
        if (!s.radarAlertEnabled || !s.radarUpdateReminderEnabled || FixedRadarManager.isSyncing()) return
        val msg = FixedRadarManager.getUpdateReminderMessage(this) ?: return
        radarUpdateDialogShownThisSession = true
        FixedRadarManager.markReminderShown(this)
        binding.root.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            AlertDialog.Builder(this)
                .setTitle("Atualizar base de radares")
                .setMessage(
                    "$msg\n\nDica: o app também atualiza sozinho a cada 7 dias ou quando você muda de região (> 35 km) com GPS e internet ligados."
                )
                .setPositiveButton("Atualizar agora") { _, _ ->
                    if (!RadarMonitorController.hasLocationPermission(this)) {
                        requestPermissionsLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    } else {
                        triggerRegionalRadarSync(force = true)
                    }
                }
                .setNeutralButton("Lembrar amanhã") { _, _ ->
                    FixedRadarManager.snoozeReminder(this, hours = 24)
                }
                .setNegativeButton("Em 7 dias") { _, _ ->
                    FixedRadarManager.snoozeReminder(this, hours = 168)
                }
                .show()
        }, 650L)
    }

    private fun promptAddManualRadarHere() {
        if (!RadarMonitorController.hasLocationPermission(this)) {
            requestPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }
        val loc = RadarMonitorController.getLastKnownLocation(this)
        if (loc == null) {
            Toast.makeText(this, "Sem posição GPS atual. Ligue o GPS do tablet e tente novamente.", Toast.LENGTH_LONG).show()
            return
        }
        val speeds = arrayOf("40 km/h", "50 km/h", "60 km/h", "70 km/h", "80 km/h", "90 km/h", "100 km/h", "110 km/h")
        val speedVals = intArrayOf(40, 50, 60, 70, 80, 90, 100, 110)
        AlertDialog.Builder(this)
            .setTitle("Marcar radar fixo neste local")
            .setItems(speeds) { _, idx ->
                val chosenLimit = speedVals[idx]
                val bearing = if (loc.hasBearing()) loc.bearing else null
                FixedRadarManager.addCustomRadar(this, loc.latitude, loc.longitude, chosenLimit, bearing)
                updateRadarStatusLabel()
                Toast.makeText(this, "Radar de ${chosenLimit} km/h salvo na sua posição atual", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun onDestroy() {
        FixedRadarManager.setStatusListener(null)
        ScreenCaptureOcrService.setStateListener(null)
        KeepAliveAutomationService.sync(applicationContext)
        voiceSpeaker?.shutdown()
        voiceSpeaker = null
        bgUiExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildPermissionStatusReport(): String {
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else true
        val overlayOk = Settings.canDrawOverlays(this)
        val accessOk = isAccessibilityEnabled()
        val locOk = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val batteryOk = isBatteryUnrestricted()

        fun tag(ok: Boolean) = if (ok) "Liberado" else "Pendente"

        val s = RideStorage.loadSettings(this)
        val enabledReadApps = buildList {
            if (s.readUberEnabled) add("Uber")
            if (s.read99Enabled) add("99")
            if (s.readInDriveEnabled) add("InDrive")
        }.ifEmpty { listOf("Nenhum marcado!") }

        val svcRunning = TabletSplitAccessibilityService.isServiceRunning
        val overlayMode = when {
            svcRunning -> "Ativo via Acessibilidade (não depende de Sobrepor Tela)"
            overlayOk -> "Sobrepor Tela liberado (aguardando ativar Acessibilidade)"
            else -> "Pendente (ative Acessibilidade ou Sobrepor Tela)"
        }

        return buildString {
            appendLine("Modo de pop-up: $overlayMode")
            appendLine("Sobrepor na Tela (extra/teste): ${tag(overlayOk)}")
            appendLine(
                if (accessOk) {
                    "Acessibilidade (Leitura + Clicador): Liberado"
                } else {
                    "Acessibilidade: Desativada"
                }
            )
            appendLine("Apps marcados p/ leitura: ${enabledReadApps.joinToString(", ")}")
            appendLine("Segundo Plano (Sem Restrição Bateria): ${tag(batteryOk)}")
            appendLine("Proteção 2º plano (Acessibilidade 100%): ${if (KeepAliveAutomationService.isForegroundRunning) "Ativa" else "Inativa"}")
            appendLine("Localização (GPS): ${tag(locOk)}")
            appendLine("Radares Fixos: ${if (s.radarAlertEnabled) "Ativo (${s.radarAlertDistanceMeters}m) · ${FixedRadarManager.buildStatusSummary(this@MainActivity)}" else "Desativado"}")
            appendLine("Leitor conectado agora: ${if (svcRunning) "Sim" else "Não"}")
            val ocrState = when {
                ScreenCaptureOcrService.isCaptureActive ->
                    "Ativo (${ScreenCaptureOcrService.lastFrameSize})"
                TabletSplitAccessibilityService.isAutoOcrReady() ->
                    "Automático ativo (via Acessibilidade)"
                else ->
                    (TabletSplitAccessibilityService.lastNativeScreenshotError ?: ScreenCaptureOcrService.lastCaptureError)
                        ?.let { "Inativo ($it)" }
                        ?: ScreenCaptureOcrService.lastStartState
            }
            appendLine("OCR 99 (Leitura Visual): $ocrState")
            appendLine("Último app lido: ${TabletSplitAccessibilityService.lastSeenAppPackage}")
            append("Status: ${TabletSplitAccessibilityService.lastScanStatus}")
        }
    }

    private fun updatePermissionStatus() {
        settingsDialogStatusText?.text = buildPermissionStatusReport()
    }

    private fun isLocatableAddress(address: String): Boolean {
        val lower = address.trim().lowercase(Locale.ROOT)
        if (lower.length < 5) return false
        if (lower.startsWith("hoje,") || lower.startsWith("amanhã,") || lower.startsWith("amanha,") || lower.startsWith("ontem,")) {
            return false
        }
        val placeholders = setOf(
            "embarque detectado na tela",
            "destino detectado na tela",
            "endereço não capturado",
            "destino não capturado",
            "origem não informada",
            "destino não informado",
            "entrada manual",
            "simulação rápida",
            "hoje, mais tarde",
            "amanhã, mais tarde",
            "amanha, mais tarde"
        )
        return lower !in placeholders
    }

    private fun openAddressInMaps(address: String) {
        val encoded = Uri.encode(address)
        try {
            val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))
            startActivity(geoIntent)
        } catch (_: Exception) {
            try {
                val webIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
                )
                startActivity(webIntent)
            } catch (_: Exception) {
                Toast.makeText(this, "Não foi possível abrir o mapa", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openRouteInMaps(
        origin: String,
        destination: String,
        stops: List<String> = emptyList()
    ) {
        val cleanOrigin = origin.trim()
        val cleanDest = destination.trim()
        val validStops = stops.map { it.trim() }.filter { it.isNotEmpty() && isLocatableAddress(it) }
        val o = Uri.encode(cleanOrigin)
        val d = Uri.encode(cleanDest)
        val waypointsParam = if (validStops.isNotEmpty()) {
            "&waypoints=" + validStops.joinToString("|") { Uri.encode(it) }
        } else {
            ""
        }
        val url = if (cleanOrigin.isNotEmpty() && isLocatableAddress(cleanOrigin)) {
            "https://www.google.com/maps/dir/?api=1&origin=$o&destination=$d$waypointsParam&travelmode=driving"
        } else {
            "https://www.google.com/maps/dir/?api=1&destination=$d$waypointsParam&travelmode=driving"
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val daddrChain = (validStops + cleanDest).joinToString("+to:") { Uri.encode(it) }
                val fallbackUrl = if (cleanOrigin.isNotEmpty() && isLocatableAddress(cleanOrigin)) {
                    "https://maps.google.com/maps?saddr=$o&daddr=$daddrChain&dirflg=d"
                } else {
                    "https://maps.google.com/maps?daddr=$daddrChain&dirflg=d"
                }
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
            } catch (_: Exception) {
                Toast.makeText(this, "Não foi possível abrir a rota no mapa", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshHistoryAndHeatmap() {
        bgUiExecutor.execute {
            val cards = RideStorage.loadCards(applicationContext)
            val heatmapCards = RideStorage.loadHeatmapCards(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                cachedCards = cards
                cachedHeatmapCards = heatmapCards
                renderSummaryKpis(cards)
                historyDirty = true
                heatmapDirty = true
                if (activeTab == 3) {
                    renderHistoryCards(cards)
                } else if (activeTab == 4 && calorSubTab == "heat") {
                    renderHeatmapSection(heatmapCards)
                }
            }
        }
    }

    private fun buildHistoryDayHeaderView(
        container: LinearLayout,
        dayKey: String,
        dayCards: List<SavedRideCard>,
        nowMs: Long,
        isFirst: Boolean
    ): View {
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_dark_card_inner)
            setPadding(padH, padV, padH, padV)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = if (isFirst) 0 else (10 * density).toInt()
                bottomMargin = (8 * density).toInt()
            }
        }
        val tvDay = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = RideStorage.formatDayLabel(dayKey, nowMs)
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val acceptedCards = dayCards.filter { it.decision == "ACCEPTED" }
        val countWord = if (dayCards.size == 1) "corrida" else "corridas"
        val summaryStr = if (acceptedCards.isNotEmpty()) {
            val acceptedGross = acceptedCards.sumOf { it.offer.fareBRL }
            "${dayCards.size} $countWord · ${acceptedCards.size} aceita${if (acceptedCards.size == 1) "" else "s"} (${RideCalculator.formatBRL(acceptedGross)})"
        } else {
            "${dayCards.size} $countWord"
        }
        val tvStats = TextView(this).apply {
            text = summaryStr
            setTextColor(Color.parseColor(if (acceptedCards.isNotEmpty()) "#34D399" else "#94A3B8"))
            textSize = 11.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        row.addView(tvDay)
        row.addView(tvStats)
        return row
    }

    private fun renderHistoryCards(cards: List<SavedRideCard>) {
        historyDirty = false
        val nowMs = System.currentTimeMillis()
        val filtered = cards.filter { c ->
            val appMatch = historyAppFilter == "ALL" || c.offer.appName.equals(historyAppFilter, ignoreCase = true)
            val decMatch = RideStorage.matchesDecisionFilter(c.decision, historyDecisionFilter)
            val tagMatch = when (historyTagFilter) {
                "CASH" -> c.offer.isCashPayment
                "STOP" -> c.offer.hasIntermediateStop
                "OUT_SP" -> c.offer.isIntermunicipal
                else -> true
            }
            val periodMatch = RideStorage.matchesHistoryPeriod(
                c.offer.timestamp,
                historyPeriodFilter,
                historyCustomDayKey,
                nowMs
            )
            appMatch && decMatch && tagMatch && periodMatch
        }.sortedByDescending { it.offer.timestamp }

        val countWord = if (filtered.size == 1) "cartão registrado" else "cartões registrados"
        val periodSuffix = if (historyPeriodFilter == "ALL" && historyCustomDayKey.isNullOrBlank()) {
            ""
        } else {
            " · ${describeActiveHistoryPeriod(nowMs)}"
        }
        binding.tvHistoryCountSubtitle.text = "${filtered.size} $countWord$periodSuffix"

        val container = binding.llSavedCardsContainer
        container.removeAllViews()

        if (filtered.isEmpty()) {
            binding.tvSavedCardsEmpty.visibility = View.VISIBLE
            return
        }
        binding.tvSavedCardsEmpty.visibility = View.GONE

        val dateFmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
        val visibleCards = filtered.take(60)
        val groupedByDay = linkedMapOf<String, MutableList<SavedRideCard>>()
        for (card in visibleCards) {
            val dKey = RideStorage.dayKeyFromTimestamp(card.offer.timestamp)
            groupedByDay.getOrPut(dKey) { mutableListOf() }.add(card)
        }

        var isFirstDayHeader = true
        groupedByDay.forEach { (dayKey, dayCards) ->
            container.addView(buildHistoryDayHeaderView(container, dayKey, dayCards, nowMs, isFirstDayHeader))
            isFirstDayHeader = false
            dayCards.forEach { c ->
                val itemView = layoutInflater.inflate(R.layout.item_saved_ride_card, container, false)
            val root = itemView.findViewById<LinearLayout>(R.id.cardRootContainer)
            val tvHeader = itemView.findViewById<TextView>(R.id.tvCardHeader)
            val tvRating = itemView.findViewById<TextView>(R.id.tvCardRating)
            val tvStatus = itemView.findViewById<TextView>(R.id.tvCardStatus)
            val layoutCardFlags = itemView.findViewById<View>(R.id.layoutCardFlags)
            val tvCardFlagStop = itemView.findViewById<TextView>(R.id.tvCardFlagStop)
            val tvCardFlagCash = itemView.findViewById<TextView>(R.id.tvCardFlagCash)
            val tvCardFlagToll = itemView.findViewById<TextView>(R.id.tvCardFlagToll)
            val tvCardFlagOutSp = itemView.findViewById<TextView>(R.id.tvCardFlagOutSp)
            val tvFare = itemView.findViewById<TextView>(R.id.tvCardFare)
            val tvPerKm = itemView.findViewById<TextView>(R.id.tvCardPerKm)
            val tvPerHour = itemView.findViewById<TextView>(R.id.tvCardPerHour)
            val tvNetProfit = itemView.findViewById<TextView>(R.id.tvCardNetProfit)
            val tvOriginLabel = itemView.findViewById<TextView>(R.id.tvCardOriginLabel)
            val tvOrigin = itemView.findViewById<TextView>(R.id.tvCardOrigin)
            val tvPickupMeta = itemView.findViewById<TextView>(R.id.tvCardPickupMeta)
            val tvDestLabel = itemView.findViewById<TextView>(R.id.tvCardDestLabel)
            val tvDest = itemView.findViewById<TextView>(R.id.tvCardDest)
            val tvTripMeta = itemView.findViewById<TextView>(R.id.tvCardTripMeta)
            val layoutCardStops = itemView.findViewById<View>(R.id.layoutCardStops)
            val tvCardStopLabel = itemView.findViewById<TextView>(R.id.tvCardStopLabel)
            val tvCardStop = itemView.findViewById<TextView>(R.id.tvCardStop)
            val btnMapOrigin = itemView.findViewById<ImageButton>(R.id.btnMapOrigin)
            val btnMapStop = itemView.findViewById<ImageButton>(R.id.btnMapStop)
            val btnMapDest = itemView.findViewById<ImageButton>(R.id.btnMapDest)
            val btnToggleAccepted = itemView.findViewById<Button>(R.id.btnToggleAccepted)
            val btnMapRoute = itemView.findViewById<Button>(R.id.btnMapRoute)
            val btnDeleteCard = itemView.findViewById<Button>(R.id.btnDeleteCard)

            when (c.calc.verdict) {
                RideVerdict.GREEN -> {
                    root.setBackgroundResource(R.drawable.bg_ride_card_green)
                    tvStatus.setTextColor(Color.parseColor("#34D399"))
                }
                RideVerdict.YELLOW -> {
                    root.setBackgroundResource(R.drawable.bg_ride_card_yellow)
                    tvStatus.setTextColor(Color.parseColor("#FBBF24"))
                }
                RideVerdict.RED -> {
                    root.setBackgroundResource(R.drawable.bg_ride_card_red)
                    tvStatus.setTextColor(Color.parseColor("#FB7185"))
                }
            }

            val whenStr = dateFmt.format(Date(c.offer.timestamp))
            tvHeader.text = "${c.offer.appName} · ${c.offer.category} · $whenStr"
            tvRating.text = "★ ${c.offer.passengerRating}"

            val decisionLabel = when (c.decision) {
                "ACCEPTED" -> if (c.autoAccepted) {
                    if (c.autoAcceptReason.isNotBlank()) {
                        "Aceita automaticamente (${c.autoAcceptReason}) · no mapa de calor"
                    } else {
                        "Aceita automaticamente · no mapa de calor"
                    }
                } else {
                    "Aceita · no mapa de calor"
                }
                "REJECTED" -> "Recusada"
                else -> "Ignorada / não aceita"
            }
            tvStatus.text = "${c.calc.verdictLabel} · $decisionLabel"

            val badgeRadiusPx = 6f * resources.displayMetrics.density
            fun bindBadge(badge: TextView, visible: Boolean, hexColor: String, label: String? = null) {
                if (visible) {
                    badge.visibility = View.VISIBLE
                    if (label != null) badge.text = label
                    badge.background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = badgeRadiusPx
                        setColor(Color.parseColor(hexColor))
                    }
                } else {
                    badge.visibility = View.GONE
                }
            }
            val hasStop = c.offer.hasIntermediateStop
            val hasCash = c.offer.isCashPayment
            val hasToll = c.offer.hasToll
            val hasOutSp = c.offer.isIntermunicipal
            val outSpLabel = if (c.offer.intermunicipalCity.isNotBlank()) {
                c.offer.intermunicipalCity.uppercase(Locale("pt", "BR")).take(14)
            } else {
                "FORA SP"
            }
            bindBadge(tvCardFlagStop, hasStop, "#D97706")
            bindBadge(tvCardFlagCash, hasCash, "#15803D")
            bindBadge(tvCardFlagToll, hasToll, "#0284C7")
            bindBadge(tvCardFlagOutSp, hasOutSp, "#7E22CE", outSpLabel)
            layoutCardFlags.visibility = if (hasStop || hasCash || hasToll || hasOutSp) View.VISIBLE else View.GONE

            tvFare.text = RideCalculator.formatBRL(c.offer.fareBRL)
            tvPerKm.text = "${RideCalculator.formatBRL(c.calc.grossPerKm)}/km"
            tvPerHour.text = "${RideCalculator.formatBRL(c.calc.grossPerHour)}/h"
            tvNetProfit.text = RideCalculator.formatBRL(c.calc.netProfitBRL)
            tvNetProfit.setTextColor(
                Color.parseColor(if (c.calc.netProfitBRL >= 0) "#34D399" else "#FB7185")
            )

            val isAccepted = c.decision == "ACCEPTED"
            if (isAccepted) {
                btnToggleAccepted.text = if (c.autoAccepted) "Auto ✓" else "Aceita ✓"
                btnToggleAccepted.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#047857"))
                btnToggleAccepted.setTextColor(Color.parseColor("#ECFDF5"))
            } else {
                btnToggleAccepted.text = "Aceitei"
                btnToggleAccepted.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#059669"))
                btnToggleAccepted.setTextColor(Color.WHITE)
            }

            btnToggleAccepted.setOnClickListener {
                val nextDecision = if (isAccepted) "DETECTED" else "ACCEPTED"
                RideStorage.updateCardDecision(this, c.offer.id, nextDecision)
                refreshHistoryAndHeatmap()
                val msg = if (nextDecision == "ACCEPTED") {
                    "Corrida marcada como aceita no Mapa de Calor"
                } else {
                    "Corrida removida do Mapa de Calor"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }

            val originRegion = RideCalculator.extractRegion(c.offer.originAddress)
            tvOriginLabel.text = "Partida · $originRegion"
            tvOrigin.text = c.offer.originAddress
            tvPickupMeta.text = String.format(
                Locale("pt", "BR"),
                "Busca: %d min (%.1f km)",
                c.offer.pickupTimeMin,
                c.offer.pickupDistanceKm
            )

            val destRegion = RideCalculator.extractRegion(c.offer.destinationAddress)
            tvDestLabel.text = "Destino · $destRegion"
            tvDest.text = c.offer.destinationAddress
            tvTripMeta.text = String.format(
                Locale("pt", "BR"),
                "Corrida: %d min (%.1f km)",
                c.offer.tripTimeMin,
                c.offer.tripDistanceKm
            )

            val validStops = c.offer.stopAddresses.map { it.trim() }.filter { it.isNotEmpty() }
            val locatableStops = validStops.filter { isLocatableAddress(it) }
            if (validStops.isNotEmpty()) {
                layoutCardStops.visibility = View.VISIBLE
                tvCardStopLabel.text = if (validStops.size == 1) {
                    "Parada intermediária"
                } else {
                    "${validStops.size} paradas intermediárias"
                }
                tvCardStop.text = if (validStops.size == 1) {
                    validStops.first()
                } else {
                    validStops.mapIndexed { idx, addr -> "${idx + 1}. $addr" }.joinToString("\n")
                }
                val firstLocatableStop = locatableStops.firstOrNull()
                btnMapStop.visibility = if (firstLocatableStop != null) View.VISIBLE else View.GONE
                btnMapStop.setOnClickListener {
                    if (firstLocatableStop != null) openAddressInMaps(firstLocatableStop)
                }
            } else {
                layoutCardStops.visibility = View.GONE
                btnMapStop.visibility = View.GONE
            }

            val originOk = isLocatableAddress(c.offer.originAddress)
            val destOk = isLocatableAddress(c.offer.destinationAddress)

            btnMapOrigin.visibility = if (originOk) View.VISIBLE else View.GONE
            btnMapOrigin.setOnClickListener { openAddressInMaps(c.offer.originAddress) }

            btnMapDest.visibility = if (destOk) View.VISIBLE else View.GONE
            btnMapDest.setOnClickListener { openAddressInMaps(c.offer.destinationAddress) }

            btnMapRoute.text = if (locatableStops.isNotEmpty()) {
                "Ver rota (${locatableStops.size + 2} pts)"
            } else {
                "Ver rota"
            }
            btnMapRoute.visibility = if (originOk && destOk) View.VISIBLE else View.GONE
            btnMapRoute.setOnClickListener {
                openRouteInMaps(c.offer.originAddress, c.offer.destinationAddress, c.offer.stopAddresses)
            }

            btnDeleteCard.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Excluir corrida")
                    .setMessage("Deseja remover esta corrida do histórico? O mapa de calor continuará salvo.")
                    .setPositiveButton("Excluir") { _, _ ->
                        RideStorage.deleteCard(this, c.offer.id)
                        refreshHistoryAndHeatmap()
                        Toast.makeText(this, "Corrida excluída", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }

            container.addView(itemView)
            }
        }
    }

    private fun renderSummaryKpis(cards: List<SavedRideCard>) {
        val nowMs = System.currentTimeMillis()
        val kpis = RideStorage.buildSummaryKpisFromCards(cards, selectedKpiPeriod, nowMs)
        binding.tvKpiAnalyzed.text = kpis.totalAnalyzed.toString()
        binding.tvKpiAnalyzedSub.text = if (kpis.acceptedCount == 1) {
            "1 aceita no período"
        } else {
            "${kpis.acceptedCount} aceitas no período"
        }
        binding.tvKpiGreenRate.text = "${kpis.greenRatePct}%"
        binding.tvKpiPeriodLabel.text = when (selectedKpiPeriod) {
            "TODAY" -> "Somente Hoje"
            "YESTERDAY" -> "Somente Ontem"
            "7D" -> "Últimos 7 dias"
            else -> "Histórico completo"
        }
        binding.tvKpiAvgHour.text = RideCalculator.formatBRL(kpis.avgPerHourBRL)
        binding.tvKpiAvgKm.text = RideCalculator.formatBRL(kpis.avgPerKmBRL)

        val daySummaries = RideStorage.buildDayComparisonSummariesFromCards(cards, nowMs)
        if (daySummaries.isEmpty()) {
            binding.tvDayComparisonSummary.text = "Ainda não há corridas registradas para comparar os dias."
            binding.btnOpenAllDaysComparison.visibility = View.GONE
            return
        }
        binding.btnOpenAllDaysComparison.visibility = View.VISIBLE
        val todayKey = RideStorage.todayDayKey(nowMs)
        val yesterdayKey = RideStorage.yesterdayDayKey(nowMs)
        val todaySummary = daySummaries.firstOrNull { it.dayKey == todayKey }
        val yesterdaySummary = daySummaries.firstOrNull { it.dayKey == yesterdayKey }
            ?: daySummaries.firstOrNull { it.dayKey != todayKey }

        binding.tvDayComparisonSummary.text = buildString {
            if (todaySummary != null) {
                appendLine(
                    "${todaySummary.label}: ${todaySummary.analyzedCount} lidas (${todaySummary.acceptedCount} aceitas) · " +
                        "${todaySummary.greenRatePct}% verdes"
                )
                appendLine(
                    "  Real: ${RideCalculator.formatBRL(todaySummary.avgPerHourBRL)}/h · " +
                        "${RideCalculator.formatBRL(todaySummary.avgPerKmBRL)}/km · Líq. aceitas ${RideCalculator.formatBRL(todaySummary.acceptedNetBRL)}"
                )
            } else {
                appendLine("Hoje: 0 corridas registradas ainda.")
            }
            if (yesterdaySummary != null) {
                appendLine(
                    "${yesterdaySummary.label}: ${yesterdaySummary.analyzedCount} lidas (${yesterdaySummary.acceptedCount} aceitas) · " +
                        "${yesterdaySummary.greenRatePct}% verdes"
                )
                append(
                    "  Real: ${RideCalculator.formatBRL(yesterdaySummary.avgPerHourBRL)}/h · " +
                        "${RideCalculator.formatBRL(yesterdaySummary.avgPerKmBRL)}/km · Líq. aceitas ${RideCalculator.formatBRL(yesterdaySummary.acceptedNetBRL)}"
                )
            }
        }.trimEnd()
    }

    private fun showAllDaysComparisonDialog() {
        val summaries = RideStorage.buildDayComparisonSummariesFromCards(cachedCards)
        if (summaries.isEmpty()) {
            Toast.makeText(this, "Ainda não há corridas registradas para comparar.", Toast.LENGTH_SHORT).show()
            return
        }
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }

        for (day in summaries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_dark_card_inner)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val title = TextView(this).apply {
                text = "${day.label} · ${day.analyzedCount} lidas · ${day.acceptedCount} aceitas (${day.greenRatePct}% verdes)"
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            val metrics = TextView(this).apply {
                text = "Ofertas: ${RideCalculator.formatBRL(day.avgPerHourBRL)}/h · ${RideCalculator.formatBRL(day.avgPerKmBRL)}/km\n" +
                    "Aceitas: ${RideCalculator.formatBRL(day.acceptedAvgPerHourBRL)}/h · ${RideCalculator.formatBRL(day.acceptedAvgPerKmBRL)}/km · " +
                    "Bruto ${RideCalculator.formatBRL(day.acceptedGrossBRL)} · Líq. ${RideCalculator.formatBRL(day.acceptedNetBRL)}"
                textSize = 11.5f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(Color.parseColor("#34D399"))
                setPadding(0, dp(4), 0, 0)
            }
            row.addView(title)
            row.addView(metrics)
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )
        }
        scroll.addView(container)

        AlertDialog.Builder(this)
            .setTitle("Comparativo de Todos os Dias")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun showAllHoursOfDayDialog() {
        val cards = cachedHeatmapCards.ifEmpty { cachedCards }
        val dayKeys = RideStorage.getAvailableDayKeysFromCards(cards, acceptedOnly = true)
            .ifEmpty { RideStorage.getAvailableDayKeysFromCards(cards, acceptedOnly = false) }
        if (dayKeys.isEmpty()) {
            Toast.makeText(this, "Ainda não há corridas registradas para analisar por hora.", Toast.LENGTH_SHORT).show()
            return
        }

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        var dialogDayKey = selectedHourlyDayKey?.takeIf { it in dayKeys } ?: dayKeys.first()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val dayScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val dayChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        dayScroll.addView(dayChipsRow)
        root.addView(dayScroll)

        val listScroll = android.widget.ScrollView(this)
        val hoursContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        listScroll.addView(hoursContainer)
        root.addView(
            listScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(360)
            ).apply { topMargin = dp(8) }
        )

        val footerSummary = TextView(this).apply {
            textSize = 11.5f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(footerSummary)

        fun renderDialogBody() {
            dayChipsRow.removeAllViews()
            val activeBg = ColorStateList.valueOf(Color.parseColor("#059669"))
            val inactiveBg = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            for (dKey in dayKeys.take(10)) {
                val isSel = dKey == dialogDayKey
                val btn = Button(this).apply {
                    text = RideStorage.formatDayLabel(dKey)
                    isAllCaps = false
                    textSize = 11.5f
                    setTextColor(Color.parseColor(if (isSel) "#FFFFFF" else "#CBD5E1"))
                    backgroundTintList = if (isSel) activeBg else inactiveBg
                    minimumWidth = 0
                    minWidth = 0
                    minimumHeight = dp(34)
                    minHeight = dp(34)
                    setPadding(dp(10), 0, dp(10), 0)
                    setOnClickListener {
                        dialogDayKey = dKey
                        renderDialogBody()
                    }
                }
                dayChipsRow.addView(
                    btn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(34)
                    ).apply { marginEnd = dp(6) }
                )
            }

            hoursContainer.removeAllViews()
            val entries = RideStorage.buildHourlyBreakdownForDayFromCards(cards, dialogDayKey, acceptedOnly = true)
            if (entries.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "Nenhuma corrida aceita em ${RideStorage.formatDayLabel(dialogDayKey)}."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                }
                hoursContainer.addView(emptyTv)
                footerSummary.text = ""
                return
            }

            entries.forEachIndexed { idx, entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_dark_card_inner)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val latestBadge = if (idx == 0) " · ÚLTIMA HORA" else ""
                val headerTv = TextView(this).apply {
                    val countWord = if (entry.acceptedCount == 1) "1 aceita" else "${entry.acceptedCount} aceitas"
                    text = "${entry.slotLabel}$latestBadge · $countWord (${entry.analyzedCount} ofertas · ${entry.greenCount} verdes)"
                    textSize = 12f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(if (idx == 0) Color.parseColor("#34D399") else Color.WHITE)
                }
                val statsTv = TextView(this).apply {
                    val regionPart = if (entry.topRegions.isNotEmpty()) "\nRegiões: ${entry.topRegions.joinToString(", ")}" else ""
                    text = "${RideCalculator.formatBRL(entry.avgPerHourBRL)}/h · ${RideCalculator.formatBRL(entry.avgPerKmBRL)}/km · " +
                        "Bruto ${RideCalculator.formatBRL(entry.totalGrossBRL)} · Líq. ${RideCalculator.formatBRL(entry.totalNetBRL)}$regionPart"
                    textSize = 11f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, dp(3), 0, 0)
                }
                row.addView(headerTv)
                row.addView(statsTv)
                hoursContainer.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                )
            }

            val daySummary = RideStorage.buildDayComparisonSummariesFromCards(cards)
                .firstOrNull { it.dayKey == dialogDayKey }
            footerSummary.text = if (daySummary != null) {
                "Total ${daySummary.label}: ${daySummary.acceptedCount} aceitas · " +
                    "${RideCalculator.formatBRL(daySummary.acceptedAvgPerHourBRL)}/h · " +
                    "${RideCalculator.formatBRL(daySummary.acceptedAvgPerKmBRL)}/km · " +
                    "Líq. ${RideCalculator.formatBRL(daySummary.acceptedNetBRL)}"
            } else {
                ""
            }
        }

        renderDialogBody()

        AlertDialog.Builder(this)
            .setTitle("Análise Hora a Hora do Dia")
            .setView(root)
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun showSelectedHexZoneDetail(zone: HeatmapHexZone) {
        val nextHour = (zone.peakHour + 1) % 24
        val peakStr = String.format(Locale("pt", "BR"), "%02dh–%02dh", zone.peakHour, nextHour)
        val gridTag = if (zone.hasGps) "Hexágono 500 m (GPS)" else "Região (sem GPS salvo)"
        binding.tvHexZoneDetail.visibility = View.VISIBLE
        binding.tvHexZoneDetail.text = buildString {
            appendLine("${zone.region} · $gridTag")
            appendLine("Índice de aceite: ${zone.acceptRatePct}% (${zone.acceptedCount}/${zone.totalOffers})")
            append("Média real: ${RideCalculator.formatBRL(zone.avgPerHour)}/h · ")
            append("${RideCalculator.formatBRL(zone.avgPerKm)}/km · ")
            append("Líq. ${RideCalculator.formatBRL(zone.totalNetBRL)} · Pico $peakStr")
        }
    }

    private fun renderHeatmapSection(cards: List<SavedRideCard> = cachedHeatmapCards) {
        heatmapDirty = false
        val hours = RideStorage.getAcceptedHoursFromCards(cards)
        if (selectedHeatmapHour != null && selectedHeatmapHour !in hours) {
            selectedHeatmapHour = null
        }

        val chipsContainer = binding.llHeatmapHourChips
        chipsContainer.removeAllViews()
        val density = resources.displayMetrics.density
        val activeBg = ColorStateList.valueOf(Color.parseColor("#059669"))
        val inactiveBg = ColorStateList.valueOf(Color.parseColor("#1E293B"))

        fun addChip(label: String, hourValue: Int?) {
            val isSelected = selectedHeatmapHour == hourValue
            val chip = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                setTextColor(Color.parseColor(if (isSelected) "#FFFFFF" else "#CBD5E1"))
                backgroundTintList = if (isSelected) activeBg else inactiveBg
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (34 * density).toInt()
                minHeight = (34 * density).toInt()
                setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
                setOnClickListener {
                    selectedHeatmapHour = hourValue
                    renderHeatmapSection(cachedHeatmapCards)
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (34 * density).toInt()
            ).apply {
                marginEnd = (6 * density).toInt()
            }
            chipsContainer.addView(chip, lp)
        }

        addChip("Todas", null)
        for (h in hours) {
            addChip(String.format(Locale("pt", "BR"), "%02dh", h), h)
        }

        val zones = RideStorage.buildHeatmapHexZonesFromCards(cards, selectedHeatmapHour)
        binding.hexHeatmapView.setZones(zones, keepSelection = true)
        val selected = binding.hexHeatmapView.getSelectedZone()
        if (selected != null) {
            showSelectedHexZoneDetail(selected)
        } else {
            binding.tvHexZoneDetail.visibility = View.GONE
        }

        // Hora a Hora separado por dia: mostra na tela apenas a ÚLTIMA HORA;
        // as demais horas do dia ficam acessíveis na caixa de diálogo logo abaixo.
        val acceptedDays = RideStorage.getAvailableDayKeysFromCards(cards, acceptedOnly = true)
        if (selectedHourlyDayKey == null || selectedHourlyDayKey !in acceptedDays) {
            val todayKey = RideStorage.todayDayKey()
            selectedHourlyDayKey = if (todayKey in acceptedDays) todayKey else acceptedDays.firstOrNull()
        }

        val dayChipsContainer = binding.llHourlyDayChips
        dayChipsContainer.removeAllViews()
        for (dKey in acceptedDays.take(7)) {
            val isSel = dKey == selectedHourlyDayKey
            val chip = Button(this).apply {
                text = RideStorage.formatDayLabel(dKey)
                isAllCaps = false
                textSize = 11f
                setTextColor(Color.parseColor(if (isSel) "#FFFFFF" else "#CBD5E1"))
                backgroundTintList = if (isSel) activeBg else inactiveBg
                minimumWidth = 0
                minWidth = 0
                minimumHeight = (30 * density).toInt()
                minHeight = (30 * density).toInt()
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                setOnClickListener {
                    selectedHourlyDayKey = dKey
                    renderHeatmapSection(cachedHeatmapCards)
                }
            }
            dayChipsContainer.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30 * density).toInt()
                ).apply { marginEnd = (6 * density).toInt() }
            )
        }

        val activeDay = selectedHourlyDayKey
        val dayEntries = if (activeDay != null) {
            RideStorage.buildHourlyBreakdownForDayFromCards(cards, activeDay, acceptedOnly = true)
        } else {
            emptyList()
        }

        if (dayEntries.isEmpty() || activeDay == null) {
            binding.tvHourlyDayBadge.text = "Sem aceitas"
            binding.tvHeatmapSummary.text =
                "Nenhuma corrida aceita ainda. Ao aceitar na Uber, 99 ou InDrive, a última hora aparece aqui."
            binding.btnShowAllHoursDialog.visibility = View.GONE
        } else {
            binding.tvHourlyDayBadge.text = RideStorage.formatDayLabel(activeDay)
            val latest = dayEntries.first()
            val prev = dayEntries.getOrNull(1)
            val countLabel = if (latest.acceptedCount == 1) "1 aceita" else "${latest.acceptedCount} aceitas"
            val offersPart = if (latest.analyzedCount > latest.acceptedCount) " de ${latest.analyzedCount} ofertas" else ""
            val regionsPart = if (latest.topRegions.isNotEmpty()) {
                "\nRegiões: ${latest.topRegions.joinToString(", ")}"
            } else {
                ""
            }
            val vsPrevPart = if (prev != null) {
                val diff = latest.avgPerHourBRL - prev.avgPerHourBRL
                val sign = if (diff >= 0) "+" else ""
                "\nVs. hora anterior (${prev.slotLabel}): $sign${RideCalculator.formatBRL(diff)}/h"
            } else {
                ""
            }
            binding.tvHeatmapSummary.text =
                "${latest.slotLabel} · $countLabel$offersPart\n" +
                    "${RideCalculator.formatBRL(latest.avgPerHourBRL)}/h · " +
                    "${RideCalculator.formatBRL(latest.avgPerKmBRL)}/km · " +
                    "Líq. ${RideCalculator.formatBRL(latest.totalNetBRL)}$regionsPart$vsPrevPart"

            val otherHoursCount = (dayEntries.size - 1).coerceAtLeast(0)
            binding.btnShowAllHoursDialog.visibility = View.VISIBLE
            binding.btnShowAllHoursDialog.text = if (otherHoursCount > 0) {
                "Analisar outras horas do dia (+$otherHoursCount faixa${if (otherHoursCount == 1) "" else "s"})"
            } else {
                "Analisar horas e comparações do dia"
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyResponsiveLayout(newConfig)
    }

    /**
     * Adapta espaçamento horizontal e legibilidade das abas principais para:
     * - Tela única de celular ou painel estreito (split em 2 ou 3)
     * - Tela dividida larga / tablet em retrato
     * - Tablet em tela única / paisagem ampla (centraliza conteúdo em largura confortável)
     */
    private fun applyResponsiveLayout(config: Configuration) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val widthDp = config.screenWidthDp
        val horizontalPadPx = when {
            widthDp >= 960 -> (((widthDp - 780) / 2f).coerceAtLeast(24f) * density).toInt()
            widthDp >= 720 -> (48f * density).toInt()
            widthDp >= 540 -> (24f * density).toInt()
            else -> (14f * density).toInt()
        }
        val scrollTabs = listOf(
            binding.scrollTabGanhos,
            binding.scrollTabClicador,
            binding.scrollTabHistorico,
            binding.scrollTabCalor,
            binding.scrollTabRadar
        )
        scrollTabs.forEach { sv ->
            sv.clipToPadding = false
            sv.setPadding(horizontalPadPx, sv.paddingTop, horizontalPadPx, sv.paddingBottom)
        }
    }
}
