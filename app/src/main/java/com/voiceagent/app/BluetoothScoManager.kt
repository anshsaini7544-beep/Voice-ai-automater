package com.voiceagent.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

class BluetoothScoManager(
    context: Context,
    private val onMicStateChanged: (BluetoothMicState) -> Unit
) {
    private val appContext: Context = context.applicationContext
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var isReceiverRegistered = false

    @Volatile
    private var scoRequested = false

    private val scoStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            try {
                when (intent.action) {
                    AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                        val state = intent.getIntExtra(
                            AudioManager.EXTRA_SCO_AUDIO_STATE,
                            AudioManager.SCO_AUDIO_STATE_ERROR
                        )
                        when (state) {
                            AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                                Log.d(TAG, "Bluetooth SCO audio connected")
                                onMicStateChanged(BluetoothMicState.SCO_ACTIVE)
                            }
                            AudioManager.SCO_AUDIO_STATE_CONNECTING -> {
                                Log.d(TAG, "Bluetooth SCO audio connecting")
                                onMicStateChanged(BluetoothMicState.SCO_CONNECTING)
                            }
                            AudioManager.SCO_AUDIO_STATE_DISCONNECTED -> {
                                Log.d(TAG, "Bluetooth SCO audio disconnected")
                                val fallback = if (isBluetoothHeadsetConnected()) {
                                    BluetoothMicState.CONNECTED_READY
                                } else {
                                    BluetoothMicState.DISCONNECTED
                                }
                                onMicStateChanged(fallback)
                            }
                            AudioManager.SCO_AUDIO_STATE_ERROR -> {
                                Log.w(TAG, "Bluetooth SCO audio error")
                                onMicStateChanged(
                                    if (isBluetoothHeadsetConnected()) {
                                        BluetoothMicState.CONNECTED_READY
                                    } else {
                                        BluetoothMicState.DISCONNECTED
                                    }
                                )
                            }
                        }
                    }

                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        val profileState = intent.getIntExtra(
                            BluetoothProfile.EXTRA_STATE,
                            BluetoothProfile.STATE_DISCONNECTED
                        )
                        if (profileState == BluetoothProfile.STATE_CONNECTED) {
                            if (scoRequested) {
                                startScoRouting()
                            } else {
                                onMicStateChanged(BluetoothMicState.CONNECTED_READY)
                            }
                        } else if (profileState == BluetoothProfile.STATE_DISCONNECTED) {
                            releaseSco()
                            onMicStateChanged(BluetoothMicState.DISCONNECTED)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling Bluetooth SCO broadcast", e)
            }
        }
    }

    fun register() {
        if (isReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(
                appContext,
                scoStateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            isReceiverRegistered = true
            refreshState()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register SCO receiver", e)
        }
    }

    fun refreshState() {
        val currentState = when {
            isScoActiveNow() -> BluetoothMicState.SCO_ACTIVE
            isBluetoothHeadsetConnected() -> BluetoothMicState.CONNECTED_READY
            else -> BluetoothMicState.DISCONNECTED
        }
        onMicStateChanged(currentState)
    }

    fun startScoRouting() {
        val am = audioManager ?: return
        scoRequested = true
        try {
            if (!isBluetoothHeadsetConnected()) {
                onMicStateChanged(BluetoothMicState.DISCONNECTED)
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val scoDevice = findBluetoothScoCommunicationDevice(am)
                if (scoDevice != null) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    val routed = am.setCommunicationDevice(scoDevice)
                    if (routed) {
                        onMicStateChanged(BluetoothMicState.SCO_ACTIVE)
                        return
                    }
                }
            }

            @Suppress("DEPRECATION")
            if (!am.isBluetoothScoOn) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                am.isBluetoothScoOn = true
                am.startBluetoothSco()
                onMicStateChanged(BluetoothMicState.SCO_CONNECTING)
            } else {
                onMicStateChanged(BluetoothMicState.SCO_ACTIVE)
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Missing Bluetooth permission for SCO routing", se)
            onMicStateChanged(BluetoothMicState.DISCONNECTED)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Bluetooth SCO routing", e)
            onMicStateChanged(BluetoothMicState.DISCONNECTED)
        }
    }

    fun releaseSco() {
        scoRequested = false
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            }
            @Suppress("DEPRECATION")
            if (am.isBluetoothScoOn) {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
            }
            am.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing Bluetooth SCO", e)
        } finally {
            refreshState()
        }
    }

    fun unregister() {
        releaseSco()
        if (!isReceiverRegistered) return
        try {
            appContext.unregisterReceiver(scoStateReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering SCO receiver", e)
        } finally {
            isReceiverRegistered = false
        }
    }

    fun isBluetoothHeadsetConnected(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasPermission = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                return hasBluetoothInputDevice()
            }
        }

        try {
            val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = btManager?.adapter
            if (adapter != null && adapter.isEnabled) {
                val headsetState = adapter.getProfileConnectionState(BluetoothProfile.HEADSET)
                if (headsetState == BluetoothProfile.STATE_CONNECTED) {
                    return true
                }
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "BluetoothAdapter query denied", se)
        } catch (e: Exception) {
            Log.w(TAG, "Error checking Bluetooth headset state", e)
        }

        return hasBluetoothInputDevice()
    }

    private fun hasBluetoothInputDevice(): Boolean {
        val am = audioManager ?: return false
        return try {
            am.getDevices(AudioManager.GET_DEVICES_INPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun findBluetoothScoCommunicationDevice(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun isScoActiveNow(): Boolean {
        val am = audioManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || am.isBluetoothScoOn
            } else {
                am.isBluetoothScoOn
            }
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "BluetoothScoManager"
    }
}
