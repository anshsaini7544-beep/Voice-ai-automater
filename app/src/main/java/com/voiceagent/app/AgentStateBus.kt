package com.voiceagent.app

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BluetoothMicState {
    DISCONNECTED,
    CONNECTED_READY,
    SCO_CONNECTING,
    SCO_ACTIVE
}

data class PendingAutomationTask(
    val prompt: String,
    val autoClickRun: Boolean,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AgentUiState(
    val isServiceRunning: Boolean = false,
    val bluetoothMicState: BluetoothMicState = BluetoothMicState.DISCONNECTED,
    val isAccessibilityEnabled: Boolean = false,
    val preferBluetoothSco: Boolean = true,
    val autoClickRun: Boolean = true,
    val lastRawCommand: String = "",
    val lastParsedIntent: String = "IDLE",
    val lastErrorMessage: String? = null
)

object AgentStateBus {
    private const val TASK_TTL_MS = 35_000L

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    @Volatile
    private var pendingTask: PendingAutomationTask? = null

    fun setServiceRunning(running: Boolean) {
        _uiState.update { it.copy(isServiceRunning = running, lastErrorMessage = null) }
    }

    fun setBluetoothMicState(state: BluetoothMicState) {
        _uiState.update { it.copy(bluetoothMicState = state) }
    }

    fun setAccessibilityEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isAccessibilityEnabled = enabled) }
    }

    fun setPreferBluetoothSco(prefer: Boolean) {
        _uiState.update { it.copy(preferBluetoothSco = prefer) }
    }

    fun setAutoClickRun(autoClick: Boolean) {
        _uiState.update { it.copy(autoClickRun = autoClick) }
    }

    fun recordCommand(rawCommand: String, parsedIntent: String) {
        _uiState.update {
            it.copy(
                lastRawCommand = rawCommand,
                lastParsedIntent = parsedIntent,
                lastErrorMessage = null
            )
        }
    }

    fun recordError(message: String) {
        _uiState.update { it.copy(lastErrorMessage = message) }
    }

    fun enqueueAutomationTask(prompt: String, autoClickRun: Boolean) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isNotEmpty()) {
            pendingTask = PendingAutomationTask(
                prompt = cleanPrompt,
                autoClickRun = autoClickRun,
                createdAtMs = System.currentTimeMillis()
            )
        }
    }

    fun peekValidPendingTask(): PendingAutomationTask? {
        val task = pendingTask ?: return null
        val age = System.currentTimeMillis() - task.createdAtMs
        if (age > TASK_TTL_MS) {
            pendingTask = null
            return null
        }
        return task
    }

    fun clearPendingTask() {
        pendingTask = null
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
