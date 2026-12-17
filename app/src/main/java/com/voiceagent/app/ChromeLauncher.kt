package com.voiceagent.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

object ChromeLauncher {
    private const val TAG = "ChromeLauncher"
    const val CHROME_PACKAGE = "com.android.chrome"
    const val AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat"

    fun launchAiStudioInChrome(
        context: Context?,
        prompt: String,
        autoClickRun: Boolean
    ): Boolean {
        if (context == null) return false

        if (prompt.isNotBlank()) {
            AgentStateBus.enqueueAutomationTask(prompt = prompt, autoClickRun = autoClickRun)
        } else {
            AgentStateBus.clearPendingTask()
        }

        val uri = Uri.parse(AI_STUDIO_URL)
        val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(CHROME_PACKAGE)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        return try {
            context.startActivity(chromeIntent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Chrome package not found, trying fallback browser", e)
            try {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                true
            } catch (fallbackEx: Exception) {
                Log.e(TAG, "Failed to launch any browser for AI Studio", fallbackEx)
                AgentStateBus.clearPendingTask()
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error launching Chrome", e)
            AgentStateBus.clearPendingTask()
            false
        }
    }
}
