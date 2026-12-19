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
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var rootScrollView: NestedScrollView
    private lateinit var tvHeroStatePill: TextView
    private lateinit var toggleLanguageGroup: MaterialButtonToggleGroup
    private lateinit var btnLangEnglish: MaterialButton
    private lateinit var btnLangHindi: MaterialButton
    private lateinit var switchPreferOffline: SwitchMaterial
    private lateinit var switchPreferBluetoothSco: SwitchMaterial
    private lateinit var switchAutoClickRun: SwitchMaterial
    private lateinit var btnToggleVoiceService: MaterialButton

    private lateinit var dotServiceStatus: View
    private lateinit var tvServiceStatus: TextView
    private lateinit var dotBluetoothStatus: View
    private lateinit var tvBluetoothStatus: TextView
    private lateinit var dotLanguageStatus: View
    private lateinit var tvLanguageStatus: TextView
    private lateinit var dotNetworkStatus: View
    private lateinit var tvNetworkStatus: TextView
    private lateinit var dotAccessibilityStatus: View
    private lateinit var tvAccessibilityStatus: TextView

    private lateinit var tvLastCommand: TextView
    private lateinit var tvParsedIntent: TextView
    private lateinit var etTestPrompt: EditText
    private lateinit var btnTestAiStudio: MaterialButton
    private lateinit var btnTestYouTube: MaterialButton
    private lateinit var btnGrantPermissions: MaterialButton
    private lateinit var btnOpenAccessibility: MaterialButton
    private lateinit var btnBatterySettings: MaterialButton

    private var bluetoothProbe: BluetoothScoManager? = null
    private var networkMonitor: NetworkStatusMonitor? = null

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

        networkMonitor = NetworkStatusMonitor(this) { mode ->
            AgentStateBus.setNetworkMode(mode)
        }.also { it.start() }
    }

    override fun onResume() {
        super.onResume()
        val a11yEnabled = AgentStateBus.isAccessibilityServiceEnabled(this)
        AgentStateBus.setAccessibilityEnabled(a11yEnabled)
        bluetoothProbe?.refreshState()
        networkMonitor?.refreshNow()
    }

    override fun onDestroy() {
        networkMonitor?.stop()
        networkMonitor = null
        bluetoothProbe = null
        super.onDestroy()
    }

    private fun bindViews() {
        rootScrollView = findViewById(R.id.rootScrollView)
        tvHeroStatePill = findViewById(R.id.tvHeroStatePill)
        toggleLanguageGroup = findViewById(R.id.toggleLanguageGroup)
        btnLangEnglish = findViewById(R.id.btnLangEnglish)
        btnLangHindi = findViewById(R.id.btnLangHindi)
        switchPreferOffline = findViewById(R.id.switchPreferOffline)
        switchPreferBluetoothSco = findViewById(R.id.switchPreferBluetoothSco)
        switchAutoClickRun = findViewById(R.id.switchAutoClickRun)
        btnToggleVoiceService = findViewById(R.id.btnToggleVoiceService)

        dotServiceStatus = findViewById(R.id.dotServiceStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        dotBluetoothStatus = findViewById(R.id.dotBluetoothStatus)
        tvBluetoothStatus = findViewById(R.id.tvBluetoothStatus)
        dotLanguageStatus = findViewById(R.id.dotLanguageStatus)
        tvLanguageStatus = findViewById(R.id.tvLanguageStatus)
        dotNetworkStatus = findViewById(R.id.dotNetworkStatus)
        tvNetworkStatus = findViewById(R.id.tvNetworkStatus)
        dotAccessibilityStatus = findViewById(R.id.dotAccessibilityStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)

        tvLastCommand = findViewById(R.id.tvLastCommand)
        tvParsedIntent = findViewById(R.id.tvParsedIntent)
        etTestPrompt = findViewById(R.id.etTestPrompt)
        btnTestAiStudio = findViewById(R.id.btnTestAiStudio)
        btnTestYouTube = findViewById(R.id.btnTestYouTube)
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
        toggleLanguageGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val language = when (checkedId) {
                R.id.btnLangHindi -> VoiceLanguage.HINDI_IN
                else -> VoiceLanguage.ENGLISH_IN
            }
            AgentStateBus.setSelectedLanguage(language)
            notifyRunningServiceConfigChanged()
        }

        switchPreferOffline.setOnCheckedChangeListener { _, isChecked ->
            AgentStateBus.setPreferOffline(isChecked)
            notifyRunningServiceConfigChanged()
        }

        switchPreferBluetoothSco.setOnCheckedChangeListener { _, isChecked ->
            AgentStateBus.setPreferBluetoothSco(isChecked)
            notifyRunningServiceConfigChanged()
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

        btnTestAiStudio.setOnClickListener {
            runAiStudioTest()
        }

        btnTestYouTube.setOnClickListener {
            runYouTubeTest()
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

    private fun notifyRunningServiceConfigChanged() {
        if (!AgentStateBus.uiState.value.isServiceRunning) return
        try {
            val intent = Intent(this, VoiceForegroundService::class.java).apply {
                action = VoiceForegroundService.ACTION_REFRESH_CONFIG
            }
            startService(intent)
        } catch (_: Exception) {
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
        val colorCyanTint = ContextCompat.getColor(this, R.color.accent_cyan_tint)
        val colorDark = ContextCompat.getColor(this, R.color.text_dark_on_cyan)
        val colorPrimaryText = ContextCompat.getColor(this, R.color.text_primary)
        val colorTransparent = ContextCompat.getColor(this, android.R.color.transparent)

        if (state.isServiceRunning) {
            tvHeroStatePill.text = getString(R.string.status_running)
            tvHeroStatePill.setTextColor(colorActive)
            tvServiceStatus.text = getString(R.string.status_running)
            tvServiceStatus.setTextColor(colorActive)
            tintDot(dotServiceStatus, colorActive)
            btnToggleVoiceService.text = getString(R.string.btn_stop_listening)
            btnToggleVoiceService.setBackgroundColor(colorInactive)
            btnToggleVoiceService.setTextColor(colorPrimaryText)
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
                tvBluetoothStatus.text = getString(R.string.status_mic_bt_sco)
                tvBluetoothStatus.setTextColor(colorActive)
                tintDot(dotBluetoothStatus, colorActive)
            }
            BluetoothMicState.SCO_CONNECTING,
            BluetoothMicState.CONNECTED_READY -> {
                tvBluetoothStatus.text = getString(R.string.status_mic_bt_ready)
                tvBluetoothStatus.setTextColor(colorCyan)
                tintDot(dotBluetoothStatus, colorCyan)
            }
            BluetoothMicState.DISCONNECTED -> {
                tvBluetoothStatus.text = getString(R.string.status_mic_phone)
                tvBluetoothStatus.setTextColor(colorWarning)
                tintDot(dotBluetoothStatus, colorWarning)
            }
        }

        if (state.selectedLanguage == VoiceLanguage.HINDI_IN) {
            tvLanguageStatus.text = getString(R.string.status_lang_hi)
            btnLangHindi.setBackgroundColor(colorCyanTint)
            btnLangHindi.setTextColor(colorCyan)
            btnLangEnglish.setBackgroundColor(colorTransparent)
            btnLangEnglish.setTextColor(colorPrimaryText)
        } else {
            tvLanguageStatus.text = getString(R.string.status_lang_en)
            btnLangEnglish.setBackgroundColor(colorCyanTint)
            btnLangEnglish.setTextColor(colorCyan)
            btnLangHindi.setBackgroundColor(colorTransparent)
            btnLangHindi.setTextColor(colorPrimaryText)
        }
        tintDot(dotLanguageStatus, colorCyan)

        if (state.networkMode == NetworkMode.ONLINE && !state.preferOffline) {
            tvNetworkStatus.text = getString(R.string.status_net_online)
            tvNetworkStatus.setTextColor(colorActive)
            tintDot(dotNetworkStatus, colorActive)
        } else {
            tvNetworkStatus.text = getString(R.string.status_net_offline)
            tvNetworkStatus.setTextColor(colorWarning)
            tintDot(dotNetworkStatus, colorWarning)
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
        tvParsedIntent.text = getString(R.string.label_parsed_intent, state.queueStatus)

        state.lastErrorMessage?.let { error ->
            if (error.isNotBlank()) {
                showToast(error)
                AgentStateBus.clearError()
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

    private fun runAiStudioTest() {
        val inputText = etTestPrompt.text?.toString()?.trim().orEmpty()
        if (inputText.isEmpty()) {
            showToast(getString(R.string.msg_empty_prompt))
            return
        }
        if (!ensureAccessibilityEnabled()) return

        val parsed = CommandParser.parse(inputText, switchAutoClickRun.isChecked)
        val steps = if (parsed is ParsedCommand.ExecuteQueue) {
            parsed.steps
        } else {
            listOf(
                AutomationStep.OpenUrlInChrome(AppLauncherHelper.AI_STUDIO_URL),
                AutomationStep.WaitForPageLoad(2200L),
                AutomationStep.InsertAiStudioPrompt(inputText)
            ) + if (switchAutoClickRun.isChecked) listOf(AutomationStep.ClickAiStudioRun) else emptyList()
        }

        val summary = CommandParser.summarizeSteps(steps)
        AgentStateBus.recordCommand(rawCommand = "TEST: $inputText", queueStatus = summary)
        AutomationQueueManager.enqueue(sourceCommand = inputText, steps = steps)
    }

    private fun runYouTubeTest() {
        if (!ensureAccessibilityEnabled()) return
        val commandText = "Open YouTube and play the first video"
        val parsed = CommandParser.parse(commandText, switchAutoClickRun.isChecked)
        if (parsed is ParsedCommand.ExecuteQueue) {
            AgentStateBus.recordCommand(rawCommand = "TEST: $commandText", queueStatus = parsed.intentSummary)
            AutomationQueueManager.enqueue(sourceCommand = commandText, steps = parsed.steps)
        }
    }

    private fun ensureAccessibilityEnabled(): Boolean {
        if (!AgentStateBus.isAccessibilityServiceEnabled(this)) {
            showToast(getString(R.string.msg_accessibility_required))
            openAccessibilitySettings()
            return false
        }
        return true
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
