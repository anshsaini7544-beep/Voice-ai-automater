package com.voiceagent.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var rootScrollView: NestedScrollView
    private lateinit var tvHeroStatePill: TextView
    private lateinit var switchPreferBluetoothSco: SwitchMaterial
    private lateinit var switchAutoClickRun: SwitchMaterial
    private lateinit var btnToggleVoiceService: MaterialButton

    private lateinit var dotServiceStatus: View
    private lateinit var tvServiceStatus: TextView
    private lateinit var dotBluetoothStatus: View
    private lateinit var tvBluetoothStatus: TextView
    private lateinit var dotAccessibilityStatus: View
    private lateinit var tvAccessibilityStatus: TextView

    private lateinit var tvLastCommand: TextView
    private lateinit var tvParsedIntent: TextView
    private lateinit var etTestPrompt: EditText
    private lateinit var btnTestAutomation: MaterialButton
    private lateinit var btnGrantPermissions: MaterialButton
    private lateinit var btnOpenAccessibility: MaterialButton
    private lateinit var btnBatterySettings: MaterialButton

    private var bluetoothProbe: BluetoothScoManager? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val audioGranted = results[Manifest.permission.RECORD_AUDIO]
                ?: hasPermission(Manifest.permission.RECORD_AUDIO)
            val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                results[Manifest.permission.BLUETOOTH_CONNECT]
                    ?: hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                true
            }

            bluetoothProbe?.refreshState()

            if (audioGranted && btGranted) {
                showToast(getString(R.string.msg_permissions_granted))
            } else {
                showToast(getString(R.string.msg_permissions_missing))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        applyWindowInsets()
        setupInteractions()
        observeAgentState()

        bluetoothProbe = BluetoothScoManager(this) { state ->
            if (!AgentStateBus.uiState.value.isServiceRunning) {
                AgentStateBus.setBluetoothMicState(state)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val a11yEnabled = AgentStateBus.isAccessibilityServiceEnabled(this)
        AgentStateBus.setAccessibilityEnabled(a11yEnabled)
        bluetoothProbe?.refreshState()
    }

    override fun onDestroy() {
        bluetoothProbe = null
        super.onDestroy()
    }

    private fun bindViews() {
        rootScrollView = findViewById(R.id.rootScrollView)
        tvHeroStatePill = findViewById(R.id.tvHeroStatePill)
        switchPreferBluetoothSco = findViewById(R.id.switchPreferBluetoothSco)
        switchAutoClickRun = findViewById(R.id.switchAutoClickRun)
        btnToggleVoiceService = findViewById(R.id.btnToggleVoiceService)

        dotServiceStatus = findViewById(R.id.dotServiceStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        dotBluetoothStatus = findViewById(R.id.dotBluetoothStatus)
        tvBluetoothStatus = findViewById(R.id.tvBluetoothStatus)
        dotAccessibilityStatus = findViewById(R.id.dotAccessibilityStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)

        tvLastCommand = findViewById(R.id.tvLastCommand)
        tvParsedIntent = findViewById(R.id.tvParsedIntent)
        etTestPrompt = findViewById(R.id.etTestPrompt)
        btnTestAutomation = findViewById(R.id.btnTestAutomation)
        btnGrantPermissions = findViewById(R.id.btnGrantPermissions)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnBatterySettings = findViewById(R.id.btnBatterySettings)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootScrollView) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
    }

    private fun setupInteractions() {
        switchPreferBluetoothSco.setOnCheckedChangeListener { _, isChecked ->
            AgentStateBus.setPreferBluetoothSco(isChecked)
        }

        switchAutoClickRun.setOnCheckedChangeListener { _, isChecked ->
            AgentStateBus.setAutoClickRun(isChecked)
        }

        btnToggleVoiceService.setOnClickListener {
            if (AgentStateBus.uiState.value.isServiceRunning) {
                stopVoiceService()
            } else {
                startVoiceServiceWithChecks()
            }
        }

        btnTestAutomation.setOnClickListener {
            runAutomationTest()
        }

        btnGrantPermissions.setOnClickListener {
            requestRequiredPermissions()
        }

        btnOpenAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }

        btnBatterySettings.setOnClickListener {
            openBatteryOptimizationSettings()
        }
    }

    private fun observeAgentState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AgentStateBus.uiState.collect { state ->
                    renderUiState(state)
                }
            }
        }
    }

    private fun renderUiState(state: AgentUiState) {
        val colorActive = ContextCompat.getColor(this, R.color.status_active)
        val colorWarning = ContextCompat.getColor(this, R.color.status_warning)
        val colorInactive = ContextCompat.getColor(this, R.color.status_inactive)
        val colorCyan = ContextCompat.getColor(this, R.color.accent_cyan)
        val colorDark = ContextCompat.getColor(this, R.color.text_dark_on_cyan)

        if (state.isServiceRunning) {
            tvHeroStatePill.text = getString(R.string.status_running)
            tvHeroStatePill.setTextColor(colorActive)
            tvServiceStatus.text = getString(R.string.status_running)
            tvServiceStatus.setTextColor(colorActive)
            tintDot(dotServiceStatus, colorActive)
            btnToggleVoiceService.text = getString(R.string.btn_stop_listening)
            btnToggleVoiceService.setBackgroundColor(colorInactive)
            btnToggleVoiceService.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        } else {
            tvHeroStatePill.text = getString(R.string.status_stopped)
            tvHeroStatePill.setTextColor(colorCyan)
            tvServiceStatus.text = getString(R.string.status_stopped)
            tvServiceStatus.setTextColor(colorInactive)
            tintDot(dotServiceStatus, colorInactive)
            btnToggleVoiceService.text = getString(R.string.btn_start_listening)
            btnToggleVoiceService.setBackgroundColor(colorCyan)
            btnToggleVoiceService.setTextColor(colorDark)
        }

        when (state.bluetoothMicState) {
            BluetoothMicState.SCO_ACTIVE -> {
                tvBluetoothStatus.text = getString(R.string.status_bt_sco_active)
                tvBluetoothStatus.setTextColor(colorActive)
                tintDot(dotBluetoothStatus, colorActive)
            }
            BluetoothMicState.SCO_CONNECTING -> {
                tvBluetoothStatus.text = getString(R.string.status_bt_connected)
                tvBluetoothStatus.setTextColor(colorCyan)
                tintDot(dotBluetoothStatus, colorCyan)
            }
            BluetoothMicState.CONNECTED_READY -> {
                tvBluetoothStatus.text = getString(R.string.status_bt_connected)
                tvBluetoothStatus.setTextColor(colorCyan)
                tintDot(dotBluetoothStatus, colorCyan)
            }
            BluetoothMicState.DISCONNECTED -> {
                tvBluetoothStatus.text = getString(R.string.status_bt_disconnected)
                tvBluetoothStatus.setTextColor(colorWarning)
                tintDot(dotBluetoothStatus, colorWarning)
            }
        }

        if (state.isAccessibilityEnabled) {
            tvAccessibilityStatus.text = getString(R.string.status_a11y_enabled)
            tvAccessibilityStatus.setTextColor(colorActive)
            tintDot(dotAccessibilityStatus, colorActive)
        } else {
            tvAccessibilityStatus.text = getString(R.string.status_a11y_disabled)
            tvAccessibilityStatus.setTextColor(colorInactive)
            tintDot(dotAccessibilityStatus, colorInactive)
        }

        tvLastCommand.text = if (state.lastRawCommand.isBlank()) {
            getString(R.string.placeholder_last_command)
        } else {
            state.lastRawCommand
        }
        tvParsedIntent.text = getString(R.string.label_parsed_intent, state.lastParsedIntent)

        state.lastErrorMessage?.let { error ->
            if (error.isNotBlank()) {
                showToast(error)
            }
        }
    }

    private fun tintDot(view: View, color: Int) {
        val drawable = view.background ?: return
        DrawableCompat.setTint(DrawableCompat.wrap(drawable.mutate()), color)
    }

    private fun startVoiceServiceWithChecks() {
        val missing = buildRequiredPermissionsList().filter { !hasPermission(it) }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return
        }

        try {
            val intent = Intent(this, VoiceForegroundService::class.java).apply {
                action = VoiceForegroundService.ACTION_START_LISTENING
            }
            ContextCompat.startForegroundService(this, intent)
        } catch (e: Exception) {
            showToast("Unable to start voice service: ${e.message}")
        }
    }

    private fun stopVoiceService() {
        try {
            val intent = Intent(this, VoiceForegroundService::class.java).apply {
                action = VoiceForegroundService.ACTION_STOP_LISTENING
            }
            startService(intent)
        } catch (_: Exception) {
            stopService(Intent(this, VoiceForegroundService::class.java))
        }
    }

    private fun runAutomationTest() {
        val promptText = etTestPrompt.text?.toString()?.trim().orEmpty()
        if (promptText.isEmpty()) {
            showToast(getString(R.string.msg_empty_prompt))
            return
        }

        if (!AgentStateBus.isAccessibilityServiceEnabled(this)) {
            showToast(getString(R.string.msg_accessibility_required))
            openAccessibilitySettings()
            return
        }

        AgentStateBus.recordCommand(
            rawCommand = "TEST: Open Chrome and AI Studio $promptText",
            parsedIntent = "OPEN_AI_STUDIO -> \"${promptText.take(48)}\""
        )

        val launched = ChromeLauncher.launchAiStudioInChrome(
            context = this,
            prompt = promptText,
            autoClickRun = switchAutoClickRun.isChecked
        )
        if (!launched) {
            showToast(getString(R.string.msg_chrome_launch_failed))
        }
    }

    private fun requestRequiredPermissions() {
        val missing = buildRequiredPermissionsList().filter { !hasPermission(it) }
        if (missing.isEmpty()) {
            showToast(getString(R.string.msg_permissions_granted))
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun buildRequiredPermissionsList(): List<String> {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return permissions
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            showToast("Unable to open Accessibility Settings: ${e.message}")
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            try {
                val appSettingsIntent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
                startActivity(appSettingsIntent)
            } catch (e: Exception) {
                showToast("Unable to open battery settings: ${e.message}")
            }
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
