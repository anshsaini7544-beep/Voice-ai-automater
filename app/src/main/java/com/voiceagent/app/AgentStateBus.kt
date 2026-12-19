package com.voiceagent.app

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AgentUiState(
    val isServiceRunning: Boolean = false,
    val bluetoothMicState: BluetoothMicState = BluetoothMicState.DISCONNECTED,
    val isAccessibilityEnabled: Boolean = false,
    val selectedLanguage: VoiceLanguage = VoiceLanguage.ENGLISH_IN,
    val networkMode: NetworkMode = NetworkMode.ONLINE,
    val preferOffline: Boolean = false,
    val preferBluetoothSco: Boolean = true,
    val autoClickRun: Boolean = true,
    val lastRawCommand: String = "",
    val queueStatus: String = "IDLE",
    val lastErrorMessage: String? = null
)

object AgentStateBus {
    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _uiState.update { it.copy(isServiceRunning = running, lastErrorMessage = null) }
    }

    fun setBluetoothMicState(state: BluetoothMicState) {
        _uiState.update { it.copy(bluetoothMicState = state) }
    }

    fun setAccessibilityEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isAccessibilityEnabled = enabled) }
    }

    fun setSelectedLanguage(language: VoiceLanguage) {
        _uiState.update { it.copy(selectedLanguage = language) }
    }

    fun setNetworkMode(mode: NetworkMode) {
        _uiState.update { it.copy(networkMode = mode) }
    }

    fun setPreferOffline(preferOffline: Boolean) {
        _uiState.update { it.copy(preferOffline = preferOffline) }
    }

    fun setPreferBluetoothSco(prefer: Boolean) {
        _uiState.update { it.copy(preferBluetoothSco = prefer) }
    }

    fun setAutoClickRun(autoClick: Boolean) {
        _uiState.update { it.copy(autoClickRun = autoClick) }
    }

    fun recordCommand(rawCommand: String, queueStatus: String) {
        _uiState.update {
            it.copy(
                lastRawCommand = rawCommand,
                queueStatus = queueStatus,
                lastErrorMessage = null
            )
        }
    }

    fun updateQueueStatus(status: String) {
        _uiState.update { it.copy(queueStatus = status) }
    }

    fun recordError(message: String) {
        _uiState.update { it.copy(lastErrorMessage = message) }
    }

    fun clearError() {
        _uiState.update { it.copy(lastErrorMessage = null) }
    }

    fun isAccessibilityServiceEnabled(context: Context?): Boolean {
        if (context == null) return false
        if (AutomationAccessibilityService.isServiceConnected) return true
        return try {
            val enabledSetting = Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            )
            if (enabledSetting != 1) return false

            val expectedComponent = ComponentName(
                context.applicationContext,
                AutomationAccessibilityService::class.java
            ).flattenToString()

            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentName = splitter.next()
                if (componentName.equals(expectedComponent, ignoreCase = true)) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
