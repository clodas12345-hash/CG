package com.rotalucro.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.rotalucro.app.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var settingsDialogStatusText: TextView? = null
    private var voiceSpeaker: RideVoiceSpeaker? = null

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        updatePermissionStatus()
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RideNotificationHelper.ensureChannels(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupSpinners()
        loadCurrentSettings()
        refreshHistoryAndHeatmap()
        voiceSpeaker = RideVoiceSpeaker(this)

        setupTabs()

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

        binding.btnSaveConfigGanhos.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            refreshHistoryAndHeatmap()
            Toast.makeText(this, "Metas de ganhos salvas com sucesso", Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveConfigClicador.setOnClickListener {
            val updated = collectSettingsFromUi()
            RideStorage.saveSettings(this, updated)
            val activeApps = listOfNotNull(
                if (updated.readUberEnabled) "Uber" else null,
                if (updated.read99Enabled) "99" else null,
                if (updated.readInDriveEnabled) "InDrive" else null
            )
            val msg = if (activeApps.isEmpty()) {
                "Salvo — nenhum app marcado para leitura"
            } else {
                "Salvo — lendo: ${activeApps.joinToString(", ")}"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        refreshHistoryAndHeatmap()
    }

    private fun showAboutDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_about_giro_certo, null)
        val ivLogo = view.findViewById<ImageView>(R.id.ivAboutLogo)
        ivLogo.setOnClickListener {
            showLargeLogoDialog()
        }

        AlertDialog.Builder(this)
            .setTitle("Sobre o Giro Certo")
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
        dialog.findViewById<android.view.View>(R.id.zoomRoot).setOnClickListener {
            dialog.dismiss()
        }
        dialog.findViewById<android.view.View>(R.id.tvCloseLargeLogo).setOnClickListener {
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
            val activeBg = ColorStateList.valueOf(Color.parseColor("#EA580C"))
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
            val activeBar = Color.parseColor("#EA580C")
            val inactiveBar = Color.parseColor("#334155")
            bar1.setBackgroundColor(if (currentStep >= 1) activeBar else inactiveBar)
            bar2.setBackgroundColor(if (currentStep >= 2) activeBar else inactiveBar)
            bar3.setBackgroundColor(if (currentStep >= 3) activeBar else inactiveBar)

            btnBack.visibility = if (currentStep > 1) View.VISIBLE else View.GONE
            if (currentStep == 3) {
                updateSuggestionPreview()
                btnNext.text = "Aplicar filtros"
                btnNext.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#16A34A"))
            } else {
                btnNext.text = "Continuar"
                btnNext.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EA580C"))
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
                    binding.etMinPerKm.setText(String.format(Locale.US, "%.2f", s.greenPerKm))
                    binding.etMinPerKmYellow.setText(String.format(Locale.US, "%.2f", s.redPerKm))
                    binding.etMinPerHour.setText(String.format(Locale.US, "%.0f", s.greenPerHour))
                    binding.etMinPerHourYellow.setText(String.format(Locale.US, "%.0f", s.redPerHour))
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
            RideNotificationHelper.showTestPushNotification(this)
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
                destinationAddress = "Toque no cartão para fechar",
                originRegion = "Centro",
                passengerRating = "4.95",
                timestamp = System.currentTimeMillis(),
                category = "Pop"
            )
            val sampleSettings = collectSettingsFromUi()
            val sampleCalc = RideCalculator.calculate(sampleOffer, sampleSettings)
            FloatingOverlayManager(this).showSemaphorePopup(
                "test_overlay",
                android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels),
                sampleOffer,
                sampleCalc,
                sampleSettings
            ) { err ->
                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            }
            if (sampleSettings.voiceReadEnabled) {
                voiceSpeaker?.speakRideVerdict(sampleOffer.fareBRL, sampleCalc.verdict)
            }
            Toast.makeText(this, "Teste de pop-up e notificação enviado", Toast.LENGTH_SHORT).show()
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Fechar", null)
            .create()

        view.findViewById<Button>(R.id.btnDialogAboutApp).setOnClickListener {
            dialog.dismiss()
            showAboutDialog()
        }

        dialog.setOnDismissListener {
            settingsDialogStatusText = null
        }

        dialog.show()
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
                Toast.makeText(this, "Abra Configurações → Aplicativos → Giro Certo → Bateria", Toast.LENGTH_LONG).show()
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
        val btnGanhos = binding.tabGanhos
        val btnClicador = binding.tabClicador
        val btnHistorico = binding.tabHistorico

        val scrollGanhos = binding.scrollTabGanhos
        val scrollClicador = binding.scrollTabClicador
        val scrollHistorico = binding.scrollTabHistorico

        fun selectTab(tab: Int) {
            val activeBg = ColorStateList.valueOf(Color.parseColor("#2563EB"))
            val inactiveBg = ColorStateList.valueOf(Color.parseColor("#1F2937"))
            val activeText = Color.parseColor("#FFFFFF")
            val inactiveText = Color.parseColor("#94A3B8")

            btnGanhos.backgroundTintList = if (tab == 1) activeBg else inactiveBg
            btnGanhos.setTextColor(if (tab == 1) activeText else inactiveText)
            scrollGanhos.visibility = if (tab == 1) View.VISIBLE else View.GONE

            btnClicador.backgroundTintList = if (tab == 2) activeBg else inactiveBg
            btnClicador.setTextColor(if (tab == 2) activeText else inactiveText)
            scrollClicador.visibility = if (tab == 2) View.VISIBLE else View.GONE

            btnHistorico.backgroundTintList = if (tab == 3) activeBg else inactiveBg
            btnHistorico.setTextColor(if (tab == 3) activeText else inactiveText)
            scrollHistorico.visibility = if (tab == 3) View.VISIBLE else View.GONE
        }

        btnGanhos.setOnClickListener { selectTab(1) }
        btnClicador.setOnClickListener { selectTab(2) }
        btnHistorico.setOnClickListener { selectTab(3) }

        selectTab(1)
    }

    private fun setupSpinners() {
        val targetApps = listOf("InDrive (Tela Direita)", "99 Motorista", "Uber Driver")
        binding.spinnerTargetApp.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, targetApps)

        val modes = listOf("Alternado (Clique + Arraste ↓)", "Somente Clique Fixo", "Somente Arraste ↓")
        binding.spinnerClickerMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)

        val positions = listOf("Lado esquerdo", "Centro", "Lado direito")
        binding.spinnerPopupPosition.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, positions)
    }

    private fun loadCurrentSettings() {
        val s = RideStorage.loadSettings(this)
        binding.etMinPerKm.setText(s.minPerKmGreen.toString())
        binding.etMinPerKmYellow.setText(s.minPerKmYellow.toString())
        binding.etMinPerHour.setText(s.minPerHourGreen.toString())
        binding.etMinPerHourYellow.setText(s.minPerHourYellow.toString())
        binding.etCostPerKm.setText(s.costPerKm.toString())
        binding.etIntervalSec.setText(s.intervalSec.toString())
        binding.etPauseSec.setText(s.pauseOnRideSec.toString())
        binding.switchClickerEnabled.isChecked = s.clickerEnabled
        binding.switchVoiceReadEnabled.isChecked = s.voiceReadEnabled
        binding.switchPushHeadsUpEnabled.isChecked = s.pushHeadsUpEnabled
        binding.cbReadUber.isChecked = s.readUberEnabled
        binding.cbRead99.isChecked = s.read99Enabled
        binding.cbReadInDrive.isChecked = s.readInDriveEnabled

        val appIdx = when {
            s.clickerTargetPackage == DriverSettings.PACKAGE_INDRIVE -> 0
            DriverSettings.is99Package(s.clickerTargetPackage) -> 1
            else -> 2
        }
        binding.spinnerTargetApp.setSelection(appIdx)

        val modeIdx = when (s.clickerMode) {
            ClickerMode.ALTERNATE -> 0
            ClickerMode.TAP -> 1
            ClickerMode.SWIPE_DOWN -> 2
        }
        binding.spinnerClickerMode.setSelection(modeIdx)

        val posIdx = when (s.popupPosition) {
            PopupPosition.LEFT -> 0
            PopupPosition.CENTER -> 1
            PopupPosition.RIGHT -> 2
        }
        binding.spinnerPopupPosition.setSelection(posIdx)
    }

    private fun collectSettingsFromUi(): DriverSettings {
        val current = RideStorage.loadSettings(this)
        val pkg = when (binding.spinnerTargetApp.selectedItemPosition) {
            0 -> DriverSettings.PACKAGE_INDRIVE
            1 -> DriverSettings.PACKAGE_99
            else -> DriverSettings.PACKAGE_UBER
        }
        val mode = when (binding.spinnerClickerMode.selectedItemPosition) {
            1 -> ClickerMode.TAP
            2 -> ClickerMode.SWIPE_DOWN
            else -> ClickerMode.ALTERNATE
        }
        val pos = when (binding.spinnerPopupPosition.selectedItemPosition) {
            1 -> PopupPosition.CENTER
            2 -> PopupPosition.RIGHT
            else -> PopupPosition.LEFT
        }
        val minKmGreen = binding.etMinPerKm.text.toString().replace(",", ".").toDoubleOrNull() ?: 2.0
        val minKmYellowRaw = binding.etMinPerKmYellow.text.toString().replace(",", ".").toDoubleOrNull() ?: 1.5
        val minHourGreen = binding.etMinPerHour.text.toString().replace(",", ".").toDoubleOrNull() ?: 45.0
        val minHourYellowRaw = binding.etMinPerHourYellow.text.toString().replace(",", ".").toDoubleOrNull() ?: 32.0

        return current.copy(
            minPerKmGreen = minKmGreen,
            minPerKmYellow = minOf(minKmYellowRaw, minKmGreen),
            minPerHourGreen = minHourGreen,
            minPerHourYellow = minOf(minHourYellowRaw, minHourGreen),
            costPerKm = binding.etCostPerKm.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.65,
            intervalSec = (binding.etIntervalSec.text.toString().toIntOrNull() ?: 3).coerceIn(1, 20),
            pauseOnRideSec = (binding.etPauseSec.text.toString().toIntOrNull() ?: 10).coerceIn(5, 30),
            clickerEnabled = binding.switchClickerEnabled.isChecked,
            clickerTargetPackage = pkg,
            clickerMode = mode,
            popupPosition = pos,
            voiceReadEnabled = binding.switchVoiceReadEnabled.isChecked,
            pushHeadsUpEnabled = binding.switchPushHeadsUpEnabled.isChecked,
            readUberEnabled = binding.cbReadUber.isChecked,
            read99Enabled = binding.cbRead99.isChecked,
            readInDriveEnabled = binding.cbReadInDrive.isChecked
        )
    }

    private fun saveSettingsFromUi() {
        val updated = collectSettingsFromUi()
        RideStorage.saveSettings(this, updated)
        Toast.makeText(this, "Configurações do Giro Certo salvas", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        voiceSpeaker?.shutdown()
        voiceSpeaker = null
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

        return buildString {
            appendLine("Notificações Push e Flutuantes: ${tag(notifOk)}")
            appendLine("Sobrepor na Tela (Pop-up): ${tag(overlayOk)}")
            appendLine("Acessibilidade (Leitura + Clicador): ${tag(accessOk)}")
            appendLine("Escopo protegido: somente Uber, 99 e InDrive")
            appendLine("Segundo Plano (Sem Restrição Bateria): ${tag(batteryOk)}")
            appendLine("Localização (GPS): ${tag(locOk)}")
            appendLine("Leitor conectado agora: ${if (TabletSplitAccessibilityService.isServiceRunning) "Sim" else "Não"}")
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

    private fun openRouteInMaps(origin: String, destination: String) {
        val d = Uri.encode(destination)
        try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$d&travelmode=driving")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Não foi possível abrir a rota no mapa", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshHistoryAndHeatmap() {
        val cards = RideStorage.loadCards(this)
        val container = binding.llSavedCardsContainer
        container.removeAllViews()

        if (cards.isEmpty()) {
            binding.tvSavedCardsEmpty.visibility = View.VISIBLE
        } else {
            binding.tvSavedCardsEmpty.visibility = View.GONE
            val dateFmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
            cards.take(30).forEach { c ->
                val itemView = layoutInflater.inflate(R.layout.item_saved_ride_card, container, false)
                val verdictBar = itemView.findViewById<View>(R.id.viewCardVerdictBar)
                val tvHeader = itemView.findViewById<TextView>(R.id.tvCardHeader)
                val tvRating = itemView.findViewById<TextView>(R.id.tvCardRating)
                val tvMetrics = itemView.findViewById<TextView>(R.id.tvCardMetrics)
                val tvStatus = itemView.findViewById<TextView>(R.id.tvCardStatus)
                val tvOriginLabel = itemView.findViewById<TextView>(R.id.tvCardOriginLabel)
                val tvOrigin = itemView.findViewById<TextView>(R.id.tvCardOrigin)
                val tvDestLabel = itemView.findViewById<TextView>(R.id.tvCardDestLabel)
                val tvDest = itemView.findViewById<TextView>(R.id.tvCardDest)
                val btnMapOrigin = itemView.findViewById<ImageButton>(R.id.btnMapOrigin)
                val btnMapDest = itemView.findViewById<ImageButton>(R.id.btnMapDest)
                val btnToggleAccepted = itemView.findViewById<Button>(R.id.btnToggleAccepted)
                val btnMapRoute = itemView.findViewById<Button>(R.id.btnMapRoute)
                val btnDeleteCard = itemView.findViewById<Button>(R.id.btnDeleteCard)

                val barColor = when (c.calc.verdict) {
                    RideVerdict.GREEN -> Color.parseColor("#16A34A")
                    RideVerdict.YELLOW -> Color.parseColor("#D97706")
                    RideVerdict.RED -> Color.parseColor("#DC2626")
                }
                verdictBar.setBackgroundColor(barColor)

                val whenStr = dateFmt.format(Date(c.offer.timestamp))
                tvHeader.text = "${c.offer.appName} · ${c.offer.category} · $whenStr"
                tvRating.text = "★ ${c.offer.passengerRating}"
                tvMetrics.text =
                    "${RideCalculator.formatBRL(c.offer.fareBRL)} · " +
                        "${RideCalculator.formatBRL(c.calc.grossPerKm)}/km · " +
                        "${RideCalculator.formatBRL(c.calc.grossPerHour)}/h · " +
                        "Líq. ${RideCalculator.formatBRL(c.calc.netProfitBRL)}"

                val isAccepted = c.decision == "ACCEPTED"
                when (c.decision) {
                    "ACCEPTED" -> {
                        tvStatus.text = "● ACEITA · contabilizada no mapa de calor"
                        tvStatus.setTextColor(Color.parseColor("#4ADE80"))
                        btnToggleAccepted.text = "Aceita ✓"
                        btnToggleAccepted.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#166534"))
                        btnToggleAccepted.setTextColor(Color.parseColor("#DCFCE7"))
                    }
                    "REJECTED" -> {
                        tvStatus.text = "● RECUSADA · fora do mapa de calor"
                        tvStatus.setTextColor(Color.parseColor("#F87171"))
                        btnToggleAccepted.text = "Aceitei"
                        btnToggleAccepted.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
                        btnToggleAccepted.setTextColor(Color.parseColor("#86EFAC"))
                    }
                    else -> {
                        tvStatus.text = "● RECEBIDA · fora do mapa de calor"
                        tvStatus.setTextColor(Color.parseColor("#94A3B8"))
                        btnToggleAccepted.text = "Aceitei"
                        btnToggleAccepted.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#14532D"))
                        btnToggleAccepted.setTextColor(Color.parseColor("#86EFAC"))
                    }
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

                tvOriginLabel.text = String.format(
                    Locale("pt", "BR"),
                    "Partida (Busca: %d min · %.1f km)",
                    c.offer.pickupTimeMin,
                    c.offer.pickupDistanceKm
                )
                tvOrigin.text = c.offer.originAddress

                tvDestLabel.text = String.format(
                    Locale("pt", "BR"),
                    "Destino (Viagem: %d min · %.1f km)",
                    c.offer.tripTimeMin,
                    c.offer.tripDistanceKm
                )
                tvDest.text = c.offer.destinationAddress

                val originOk = isLocatableAddress(c.offer.originAddress)
                val destOk = isLocatableAddress(c.offer.destinationAddress)

                btnMapOrigin.visibility = if (originOk) View.VISIBLE else View.GONE
                btnMapOrigin.setOnClickListener { openAddressInMaps(c.offer.originAddress) }

                btnMapDest.visibility = if (destOk) View.VISIBLE else View.GONE
                btnMapDest.setOnClickListener { openAddressInMaps(c.offer.destinationAddress) }

                btnMapRoute.visibility = if (originOk && destOk) View.VISIBLE else View.GONE
                btnMapRoute.setOnClickListener {
                    openRouteInMaps(c.offer.originAddress, c.offer.destinationAddress)
                }

                btnDeleteCard.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Excluir corrida")
                        .setMessage("Deseja remover esta corrida do histórico?")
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

        val heatmap = RideStorage.buildHeatmapSummary(this)
        binding.tvHeatmapSummary.text = if (heatmap.isEmpty()) {
            "Nenhuma corrida aceita ainda. O mapa de calor é atualizado de hora em hora somente com corridas aceitas."
        } else {
            heatmap.joinToString("\n\n")
        }
    }
}
