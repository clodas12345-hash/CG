package com.rotalucro.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.rotalucro.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupSpinners()
        loadCurrentSettings()
        refreshHistoryAndHeatmap()

        binding.btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnGrantAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnSaveConfig.setOnClickListener {
            saveSettingsFromUi()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        refreshHistoryAndHeatmap()
    }

    private fun setupSpinners() {
        val targetApps = listOf("InDrive (Tela Direita)", "99 Motorista", "Uber Driver")
        binding.spinnerTargetApp.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, targetApps)

        val modes = listOf("Alternado (Clique + Arraste ↓)", "Somente Clique Fixo", "Somente Arraste ↓")
        binding.spinnerClickerMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
    }

    private fun loadCurrentSettings() {
        val s = RideStorage.loadSettings(this)
        binding.etMinPerKm.setText(s.minPerKmGreen.toString())
        binding.etMinPerHour.setText(s.minPerHourGreen.toString())
        binding.etCostPerKm.setText(s.costPerKm.toString())
        binding.etIntervalSec.setText(s.intervalSec.toString())
        binding.etPauseSec.setText(s.pauseOnRideSec.toString())
        binding.switchClickerEnabled.isChecked = s.clickerEnabled

        val appIdx = when (s.clickerTargetPackage) {
            DriverSettings.PACKAGE_INDRIVE -> 0
            DriverSettings.PACKAGE_99 -> 1
            else -> 2
        }
        binding.spinnerTargetApp.setSelection(appIdx)

        val modeIdx = when (s.clickerMode) {
            ClickerMode.ALTERNATE -> 0
            ClickerMode.TAP -> 1
            ClickerMode.SWIPE_DOWN -> 2
        }
        binding.spinnerClickerMode.setSelection(modeIdx)
    }

    private fun saveSettingsFromUi() {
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

        val updated = current.copy(
            minPerKmGreen = binding.etMinPerKm.text.toString().toDoubleOrNull() ?: 2.0,
            minPerHourGreen = binding.etMinPerHour.text.toString().toDoubleOrNull() ?: 45.0,
            costPerKm = binding.etCostPerKm.text.toString().toDoubleOrNull() ?: 0.65,
            intervalSec = (binding.etIntervalSec.text.toString().toIntOrNull() ?: 3).coerceIn(1, 20),
            pauseOnRideSec = (binding.etPauseSec.text.toString().toIntOrNull() ?: 10).coerceIn(5, 30),
            clickerEnabled = binding.switchClickerEnabled.isChecked,
            clickerTargetPackage = pkg,
            clickerMode = mode
        )
        RideStorage.saveSettings(this, updated)
        Toast.makeText(this, "Configurações do RotaLucro salvas", Toast.LENGTH_SHORT).show()
    }

    private fun updatePermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        binding.tvOverlayStatus.text =
            if (overlayOk) "Janela Flutuante: Ativa" else "Janela Flutuante: Pendente"
    }

    private fun refreshHistoryAndHeatmap() {
        val cards = RideStorage.loadCards(this)
        if (cards.isEmpty()) {
            binding.tvSavedCards.text = "Nenhum cartão salvo ainda. Quando aparecer corrida na 99, Uber ou InDrive, o cartão completo será salvo aqui."
        } else {
            val preview = cards.take(6).joinToString("\n\n") { c ->
                "${c.offer.appName} · ${RideCalculator.formatBRL(c.offer.fareBRL)} (${RideCalculator.formatBRL(c.calc.grossPerKm)}/km · ${RideCalculator.formatBRL(c.calc.grossPerHour)}/h)\n" +
                    "★ ${c.offer.passengerRating} · Busca: ${c.offer.pickupTimeMin}m · Viagem: ${c.offer.tripTimeMin}m\n" +
                    "${c.offer.originAddress} → ${c.offer.destinationAddress}"
            }
            binding.tvSavedCards.text = preview
        }

        val heatmap = RideStorage.buildHeatmapSummary(this)
        binding.tvHeatmapSummary.text = if (heatmap.isEmpty()) {
            "Sem dados suficientes para o mapa de calor ainda."
        } else {
            heatmap.joinToString("\n")
        }
    }
}
