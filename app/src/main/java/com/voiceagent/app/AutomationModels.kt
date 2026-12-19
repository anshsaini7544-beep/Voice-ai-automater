package com.voiceagent.app

enum class VoiceLanguage(
    val localeTag: String,
    val shortCode: String
) {
    ENGLISH_IN(localeTag = "en-IN", shortCode = "EN"),
    HINDI_IN(localeTag = "hi-IN", shortCode = "HI")
}

enum class NetworkMode {
    ONLINE,
    OFFLINE
}

enum class BluetoothMicState {
    DISCONNECTED,
    CONNECTED_READY,
    SCO_CONNECTING,
    SCO_ACTIVE
}

enum class ScrollDirection {
    UP,
    DOWN
}

enum class GlobalNavAction {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS
}

sealed class AutomationStep {
    data class OpenApp(
        val appQuery: String,
        val packageNameHint: String? = null
    ) : AutomationStep()

    data class OpenUrlInChrome(
        val url: String
    ) : AutomationStep()

    data class WaitForApp(
        val targetPackageHint: String? = null,
        val delayMs: Long = 1600L
    ) : AutomationStep()

    data class WaitForPageLoad(
        val delayMs: Long = 2000L
    ) : AutomationStep()

    data class PlayFirstYouTubeVideo(
        val maxAttempts: Int = 6
    ) : AutomationStep()

    data class InsertAiStudioPrompt(
        val prompt: String
    ) : AutomationStep()

    data object ClickAiStudioRun : AutomationStep()

    data class ClickTextOnScreen(
        val targetText: String
    ) : AutomationStep()

    data class TypeTextOnScreen(
        val text: String
    ) : AutomationStep()

    data class ScrollScreen(
        val direction: ScrollDirection
    ) : AutomationStep()

    data class GlobalNavigation(
        val action: GlobalNavAction
    ) : AutomationStep()
}
