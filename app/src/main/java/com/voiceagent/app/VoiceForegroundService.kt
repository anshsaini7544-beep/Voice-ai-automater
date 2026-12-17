package com.voiceagent.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R
import java.util.Locale

class VoiceForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var bluetoothScoManager: BluetoothScoManager? = null

    @Volatile
    private var isServiceActive = false

    @Volatile
    private var isListeningNow = false

    @Volatile
    private var isStopping = false

    private var consecutiveErrorCount = 0

    private val restartRunnable = Runnable {
        if (isServiceActive && !isStopping) {
            startListeningCycle()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        bluetoothScoManager = BluetoothScoManager(this) { micState ->
            AgentStateBus.setBluetoothMicState(micState)
            if (isServiceActive) {
                updateNotificationForState(micState)
            }
        }.also { it.register() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LISTENING) {
            stopServiceGracefully()
            return START_NOT_STICKY
        }

        if (!hasRecordAudioPermission()) {
            Log.e(TAG, "RECORD_AUDIO permission missing; stopping VoiceForegroundService")
            AgentStateBus.recordError(getString(R.string.msg_permissions_missing))
            stopSelf()
            return START_NOT_STICKY
        }

        if (!promoteToForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }

        isServiceActive = true
        isStopping = false
        AgentStateBus.setServiceRunning(true)

        if (AgentStateBus.uiState.value.preferBluetoothSco) {
            bluetoothScoManager?.startScoRouting()
        } else {
            bluetoothScoManager?.releaseSco()
        }

        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed({ startListeningCycle() }, 350L)

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isStopping = true
        isServiceActive = false
        isListeningNow = false
        mainHandler.removeCallbacksAndMessages(null)
        destroySpeechRecognizer()
        try {
            bluetoothScoManager?.unregister()
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering BluetoothScoManager", e)
        }
        AgentStateBus.setServiceRunning(false)
        super.onDestroy()
    }

    private fun promoteToForeground(): Boolean {
        return try {
            val notification = buildNotification(
                contentText = getString(R.string.notification_text_listening)
            )
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Unable to promote service to foreground", e)
            AgentStateBus.recordError("Foreground microphone start failed: ${e.message}")
            false
        }
    }

    private fun startListeningCycle() {
        if (!isServiceActive || isStopping || isListeningNow) return
        if (!hasRecordAudioPermission()) {
            stopServiceGracefully()
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Log.e(TAG, "SpeechRecognizer is unavailable on this device")
            AgentStateBus.recordError("Speech recognition service unavailable on device.")
            stopServiceGracefully()
            return
        }

        try {
            if (AgentStateBus.uiState.value.preferBluetoothSco) {
                bluetoothScoManager?.startScoRouting()
            }

            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext).apply {
                    setRecognitionListener(createRecognitionListener())
                }
            }

            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }

            isListeningNow = true
            speechRecognizer?.startListening(recognizerIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SpeechRecognizer", e)
            isListeningNow = false
            destroySpeechRecognizer()
            scheduleRestart(1200L)
        }
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                consecutiveErrorCount = 0
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isListeningNow = false
            }

            override fun onError(error: Int) {
                isListeningNow = false
                if (!isServiceActive || isStopping) return

                consecutiveErrorCount++
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 350L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        destroySpeechRecognizer()
                        900L
                    }
                    SpeechRecognizer.ERROR_AUDIO,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        destroySpeechRecognizer()
                        1200L
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        AgentStateBus.recordError(getString(R.string.msg_permissions_missing))
                        stopServiceGracefully()
                        return
                    }
                    else -> (700L * consecutiveErrorCount.coerceAtMost(5))
                }

                Log.d(TAG, "SpeechRecognizer error=$error, restarting in ${delayMs}ms")
                scheduleRestart(delayMs)
            }

            override fun onResults(results: Bundle?) {
                isListeningNow = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val topTranscript = matches?.firstOrNull()?.trim().orEmpty()

                var restartDelayMs = 450L
                if (topTranscript.isNotEmpty()) {
                    val parsed = CommandParser.parse(topTranscript)
                    AgentStateBus.recordCommand(
                        rawCommand = topTranscript,
                        parsedIntent = CommandParser.intentLabel(parsed)
                    )

                    when (parsed) {
                        is ParsedCommand.OpenAiStudio -> {
                            val launched = ChromeLauncher.launchAiStudioInChrome(
                                context = applicationContext,
                                prompt = parsed.prompt,
                                autoClickRun = AgentStateBus.uiState.value.autoClickRun
                            )
                            if (!launched) {
                                AgentStateBus.recordError(getString(R.string.msg_chrome_launch_failed))
                            }
                            restartDelayMs = 2400L
                        }
                        is ParsedCommand.StopListening -> {
                            stopServiceGracefully()
                            return
                        }
                        is ParsedCommand.Unknown -> Unit
                    }
                }

                if (isServiceActive && !isStopping) {
                    scheduleRestart(restartDelayMs)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun destroySpeechRecognizer() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            Log.w(TAG, "Error destroying SpeechRecognizer", e)
        } finally {
            speechRecognizer = null
            isListeningNow = false
        }
    }

    private fun stopServiceGracefully() {
        isStopping = true
        isServiceActive = false
        mainHandler.removeCallbacksAndMessages(null)
        destroySpeechRecognizer()
        bluetoothScoManager?.releaseSco()
        AgentStateBus.setServiceRunning(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }

    private fun updateNotificationForState(micState: BluetoothMicState) {
        try {
            val text = when (micState) {
                BluetoothMicState.SCO_CONNECTING -> getString(R.string.notification_text_sco_connecting)
                else -> getString(R.string.notification_text_listening)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (e: Exception) {
            Log.w(TAG, "Unable to update notification", e)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openDashboardIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openDashboardIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, VoiceForegroundService::class.java).apply {
            action = ACTION_STOP_LISTENING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notification_action_stop), stopPendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "VoiceForegroundService"
        private const val CHANNEL_ID = "voice_agent_listener_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START_LISTENING = "com.voiceagent.app.ACTION_START_LISTENING"
        const val ACTION_STOP_LISTENING = "com.voiceagent.app.ACTION_STOP_LISTENING"
    }
}
