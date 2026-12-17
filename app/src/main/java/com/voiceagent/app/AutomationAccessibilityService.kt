package com.voiceagent.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class AutomationAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isProcessing = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceConnected = true
        AgentStateBus.setAccessibilityEnabled(true)
        Log.i(TAG, "AutomationAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg != ChromeLauncher.CHROME_PACKAGE) return

        val pendingTask = AgentStateBus.peekValidPendingTask() ?: return
        if (!isProcessing.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                executeAutomationFlow(pendingTask)
            } catch (e: Exception) {
                Log.e(TAG, "Automation flow error", e)
            } finally {
                isProcessing.set(false)
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AutomationAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceConnected = false
        AgentStateBus.setAccessibilityEnabled(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isServiceConnected = false
        AgentStateBus.setAccessibilityEnabled(false)
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private suspend fun executeAutomationFlow(task: PendingAutomationTask) {
        // Give Chrome and AI Studio web UI time to stabilize if just launched
        delay(550L)

        val root = safeRootInActiveWindow() ?: return
        if (!isAiStudioPageOrWebContent(root)) {
            return
        }

        val inputNode = findPromptInputNode(root) ?: return

        val textApplied = applyPromptToNode(inputNode, task.prompt)
        if (!textApplied) {
            Log.w(TAG, "Prompt input node found but text injection failed")
            return
        }

        if (task.autoClickRun) {
            delay(450L)
            val refreshedRoot = safeRootInActiveWindow()
            val runButton = refreshedRoot?.let { findRunButtonNode(it) }
            if (runButton != null) {
                val clicked = clickNodeSafely(runButton)
                Log.i(TAG, "AI Studio Run button clicked=$clicked")
            } else {
                Log.w(TAG, "AI Studio Run button not found after prompt entry")
            }
        }

        AgentStateBus.clearPendingTask()
    }

    private fun safeRootInActiveWindow(): AccessibilityNodeInfo? {
        return try {
            rootInActiveWindow
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read rootInActiveWindow", e)
            null
        }
    }

    private fun isAiStudioPageOrWebContent(root: AccessibilityNodeInfo): Boolean {
        val nodes = collectNodes(root, maxDepth = 42)
        var hasWebView = false
        for (node in nodes) {
            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            val text = node.text?.toString().orEmpty().lowercase()
            val desc = node.contentDescription?.toString().orEmpty().lowercase()
            val className = node.className?.toString().orEmpty()

            if ((viewId.contains("url_bar") || viewId.contains("location_bar")) &&
                (text.contains("aistudio.google.com") || text.contains("aistudio"))
            ) {
                return true
            }
            if (text.contains("ai studio") || desc.contains("ai studio")) {
                return true
            }
            if (className == "android.webkit.WebView") {
                hasWebView = true
            }
        }
        // Only fall back to true if a WebView is actively rendered and not just a Chrome tab switcher
        return hasWebView && nodes.any { isPromptInputCandidate(it) }
    }

    private fun findPromptInputNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = collectNodes(root, maxDepth = 48)
        val candidates = nodes.filter { isPromptInputCandidate(it) }
        if (candidates.isEmpty()) return null

        // Score candidates so we reliably pick the AI Studio prompt box rather than search/model fields
        return candidates.maxByOrNull { node ->
            var score = 0
            val hint = getHintOrLabel(node).lowercase()
            val className = node.className?.toString().orEmpty().lowercase()
            val bounds = Rect()
            node.getBoundsInScreen(bounds)

            if (hint.contains("prompt") || hint.contains("type something") ||
                hint.contains("start typing") || hint.contains("enter a prompt") ||
                hint.contains("ask")
            ) {
                score += 100
            }
            if (className.contains("edittext")) score += 40
            if (node.isFocusable) score += 15
            if (node.isEnabled) score += 15
            if (bounds.width() > 250) score += 20
            // AI Studio's prompt bar usually sits in the lower half of the viewport
            if (bounds.top > 400) score += 15
            score
        }
    }

    private fun isPromptInputCandidate(node: AccessibilityNodeInfo): Boolean {
        if (!node.isVisibleToUser || !node.isEnabled) return false

        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        // Never touch Chrome's omnibox, toolbar, or find-in-page bars
        if (viewId.contains("url_bar") ||
            viewId.contains("location_bar") ||
            viewId.contains("search_box") ||
            viewId.contains("find_query") ||
            viewId.contains("toolbar")
        ) {
            return false
        }

        val className = node.className?.toString().orEmpty()
        val isEditableOrTextField = node.isEditable ||
            className.equals("android.widget.EditText", ignoreCase = true)

        if (!isEditableOrTextField) return false

        val hint = getHintOrLabel(node).lowercase()
        if (hint.contains("search") && !hint.contains("prompt")) {
            return false
        }

        return true
    }

    private suspend fun applyPromptToNode(node: AccessibilityNodeInfo, prompt: String): Boolean {
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Exception) {
        }

        // Strategy 1: Direct Accessibility ACTION_SET_TEXT
        val setTextSuccess = try {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_SET_TEXT failed, trying clipboard paste", e)
            false
        }

        if (setTextSuccess) {
            return true
        }

        // Strategy 2: Clipboard + ACTION_PASTE (essential for Chrome contenteditable / rich web editors)
        return withContext(Dispatchers.Main) {
            try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("VoiceAgentPrompt", prompt))
                    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                } else {
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Clipboard ACTION_PASTE fallback failed", e)
                false
            }
        }
    }

    private fun findRunButtonNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = collectNodes(root, maxDepth = 48)
        val candidates = nodes.filter { node ->
            if (!node.isVisibleToUser || !node.isEnabled) return@filter false
            val text = node.text?.toString()?.trim().orEmpty().lowercase()
            val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
            val label = if (text.isNotEmpty()) text else desc

            label == "run" ||
                label.startsWith("run ") ||
                label == "run prompt" ||
                label == "send" ||
                label == "submit" ||
                desc.contains("run prompt")
        }

        return candidates.firstOrNull { it.isClickable }
            ?: candidates.firstOrNull()?.let { findClickableParent(it) }
    }

    private fun findClickableParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable && current.isEnabled) {
                return current
            }
            current = current.parent
            hops++
        }
        return null
    }

    private fun clickNodeSafely(node: AccessibilityNodeInfo): Boolean {
        try {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_CLICK failed, attempting gesture tap", e)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    val path = Path().apply {
                        moveTo(rect.exactCenterX(), rect.exactCenterY())
                    }
                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                        .build()
                    return dispatchGesture(gesture, null, mainHandler)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Gesture tap fallback failed", e)
            }
        }
        return false
    }

    private fun getHintOrLabel(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
        }
        node.contentDescription?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
        node.text?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
        return parts.joinToString(" ")
    }

    private fun collectNodes(
        root: AccessibilityNodeInfo,
        maxDepth: Int
    ): List<AccessibilityNodeInfo> {
        val collected = ArrayList<AccessibilityNodeInfo>(64)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)

        while (queue.isNotEmpty() && collected.size < MAX_NODES_TRAVERSED) {
            val (current, depth) = queue.removeFirst()
            collected.add(current)
            if (depth >= maxDepth) continue

            val childCount = try {
                current.childCount
            } catch (_: Exception) {
                0
            }
            for (i in 0 until childCount) {
                val child = try {
                    current.getChild(i)
                } catch (_: Exception) {
                    null
                }
                if (child != null) {
                    queue.add(child to (depth + 1))
                }
            }
        }
        return collected
    }

    companion object {
        private const val TAG = "AutomationA11yService"
        private const val MAX_NODES_TRAVERSED = 400

        @Volatile
        var isServiceConnected: Boolean = false
            private set
    }
}
