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
    private val isExecutingQueue = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceConnected = true
        AgentStateBus.setAccessibilityEnabled(true)
        AutomationQueueManager.setOnQueueAvailableListener {
            triggerPendingQueueExecution()
        }
        Log.i(TAG, "AutomationAccessibilityService connected")
        triggerPendingQueueExecution()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (AutomationQueueManager.peekValidSequence() != null) {
            triggerPendingQueueExecution()
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AutomationAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceConnected = false
        AgentStateBus.setAccessibilityEnabled(false)
        AutomationQueueManager.setOnQueueAvailableListener(null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isServiceConnected = false
        AgentStateBus.setAccessibilityEnabled(false)
        AutomationQueueManager.setOnQueueAvailableListener(null)
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun triggerPendingQueueExecution() {
        val sequence = AutomationQueueManager.peekValidSequence() ?: return
        if (!isExecutingQueue.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                executeSequence(sequence)
            } catch (e: Exception) {
                Log.e(TAG, "Error executing automation sequence", e)
                AgentStateBus.updateQueueStatus("ERROR: ${e.message ?: "EXECUTION FAILED"}")
            } finally {
                AutomationQueueManager.consumeIfMatching(sequence.id)
                isExecutingQueue.set(false)
                // Check if a newer sequence arrived while this one ran
                if (AutomationQueueManager.peekValidSequence() != null) {
                    triggerPendingQueueExecution()
                }
            }
        }
    }

    private suspend fun executeSequence(sequence: AutomationTaskSequence) {
        val total = sequence.steps.size
        for ((index, step) in sequence.steps.withIndex()) {
            val latest = AutomationQueueManager.peekValidSequence()
            if (latest != null && latest.id != sequence.id) {
                Log.i(TAG, "Preempted by newer sequence ${latest.id}")
                return
            }

            AgentStateBus.updateQueueStatus("STEP ${index + 1}/$total: ${describeStep(step)}")
            val stepSucceeded = executeStep(step)
            Log.d(TAG, "Step ${index + 1}/$total (${describeStep(step)}) result=$stepSucceeded")
        }
        AgentStateBus.updateQueueStatus("COMPLETED (${sequence.steps.size} STEPS)")
    }

    private suspend fun executeStep(step: AutomationStep): Boolean {
        return when (step) {
            is AutomationStep.OpenApp -> {
                AppLauncherHelper.launchApp(
                    context = applicationContext,
                    appQuery = step.appQuery,
                    packageNameHint = step.packageNameHint
                )
            }

            is AutomationStep.OpenUrlInChrome -> {
                AppLauncherHelper.launchUrlInChrome(
                    context = applicationContext,
                    url = step.url
                )
            }

            is AutomationStep.WaitForApp -> {
                waitForTargetApp(step.targetPackageHint, step.delayMs)
            }

            is AutomationStep.WaitForPageLoad -> {
                waitForChromePageReady(step.delayMs)
            }

            is AutomationStep.PlayFirstYouTubeVideo -> {
                playFirstVisibleYouTubeVideo(step.maxAttempts)
            }

            is AutomationStep.InsertAiStudioPrompt -> {
                insertPromptIntoAiStudioWithRetries(step.prompt)
            }

            is AutomationStep.ClickAiStudioRun -> {
                clickAiStudioRunWithRetries()
            }

            is AutomationStep.ClickTextOnScreen -> {
                clickMatchingTextOnScreen(step.targetText)
            }

            is AutomationStep.TypeTextOnScreen -> {
                typeTextIntoFocusedOrVisibleInput(step.text)
            }

            is AutomationStep.ScrollScreen -> {
                scrollActiveScreen(step.direction)
            }

            is AutomationStep.GlobalNavigation -> {
                performGlobalNav(step.action)
            }
        }
    }

    private suspend fun waitForTargetApp(packageHint: String?, delayMs: Long): Boolean {
        if (packageHint.isNullOrBlank()) {
            delay(delayMs)
            return true
        }
        val deadline = System.currentTimeMillis() + delayMs + 2500L
        while (System.currentTimeMillis() < deadline) {
            val activePkg = safeRootInActiveWindow()?.packageName?.toString().orEmpty()
            if (activePkg == packageHint) {
                delay(700L)
                return true
            }
            delay(250L)
        }
        return false
    }

    private suspend fun waitForChromePageReady(delayMs: Long): Boolean {
        delay(delayMs)
        val deadline = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < deadline) {
            val root = safeRootInActiveWindow()
            if (root != null && root.packageName?.toString() == AppLauncherHelper.CHROME_PACKAGE) {
                if (isAiStudioPageOrWebContent(root)) {
                    return true
                }
            }
            delay(350L)
        }
        return false
    }

    private suspend fun playFirstVisibleYouTubeVideo(maxAttempts: Int): Boolean {
        repeat(maxAttempts) { attempt ->
            val root = safeRootInActiveWindow()
            if (root != null && root.packageName?.toString() == AppLauncherHelper.YOUTUBE_PACKAGE) {
                val videoNode = findFirstYouTubeVideoNode(root)
                if (videoNode != null && clickNodeSafely(videoNode)) {
                    return true
                }
            }
            delay(if (attempt == 0) 700L else 600L)
        }
        return false
    }

    private fun findFirstYouTubeVideoNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = collectNodes(root, maxDepth = 36)
        val screenHeight = resources.displayMetrics.heightPixels
        val topToolbarLimit = (screenHeight * 0.14f).toInt()
        val bottomNavLimit = (screenHeight * 0.87f).toInt()

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()

        for (node in nodes) {
            if (!node.isVisibleToUser || !node.isEnabled) continue
            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            val desc = node.contentDescription?.toString().orEmpty()
            val descLower = desc.lowercase()

            // Skip Chrome/YouTube top bar, search bar, filter chips, Shorts shelf, and bottom nav
            if (viewId.contains("bottom_navigation") ||
                viewId.contains("pivot_bar") ||
                viewId.contains("toolbar") ||
                viewId.contains("search") ||
                viewId.contains("chip") ||
                descLower.contains("shorts") ||
                descLower.contains("sponsored") ||
                descLower == "home" ||
                descLower == "subscriptions" ||
                descLower == "library" ||
                descLower == "you"
            ) {
                continue
            }

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.isEmpty) continue
            if (bounds.top < topToolbarLimit || bounds.bottom > bottomNavLimit) continue
            if (bounds.width() < 260 || bounds.height() < 150) continue

            var score = 0
            val clickableTarget = if (node.isClickable) node else findClickableParent(node)
            if (clickableTarget == null) continue

            if (descLower.contains("minute") ||
                descLower.contains("second") ||
                descLower.contains("hour") ||
                descLower.contains("views") ||
                descLower.contains("ago") ||
                descLower.contains("play video")
            ) {
                score += 120
            }
            if (viewId.contains("thumbnail") || viewId.contains("video")) {
                score += 60
            }
            if (bounds.height() >= 280) {
                score += 40
            }
            // Prefer higher (first) visible video item on screen
            score -= (bounds.top / 40)

            if (score > 0 || (bounds.width() > 450 && bounds.height() > 260)) {
                candidates.add(clickableTarget to score)
            }
        }

        return candidates.maxByOrNull { it.second }?.first
    }

    private suspend fun insertPromptIntoAiStudioWithRetries(prompt: String): Boolean {
        repeat(6) {
            val root = safeRootInActiveWindow()
            if (root != null && root.packageName?.toString() == AppLauncherHelper.CHROME_PACKAGE) {
                val inputNode = findPromptInputNode(root)
                if (inputNode != null && applyTextToNode(inputNode, prompt)) {
                    return true
                }
            }
            delay(500L)
        }
        return false
    }

    private suspend fun clickAiStudioRunWithRetries(): Boolean {
        delay(450L)
        repeat(5) {
            val root = safeRootInActiveWindow()
            if (root != null && root.packageName?.toString() == AppLauncherHelper.CHROME_PACKAGE) {
                val runButton = findRunButtonNode(root)
                if (runButton != null && clickNodeSafely(runButton)) {
                    return true
                }
            }
            delay(400L)
        }
        return false
    }

    private fun clickMatchingTextOnScreen(targetText: String): Boolean {
        val root = safeRootInActiveWindow() ?: return false
        val query = targetText.trim().lowercase()
        if (query.isEmpty()) return false

        val nodes = collectNodes(root, maxDepth = 42)
        val exactMatch = nodes.firstOrNull { node ->
            if (!node.isVisibleToUser) return@firstOrNull false
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            text == query || desc == query
        }

        val partialMatch = exactMatch ?: nodes.firstOrNull { node ->
            if (!node.isVisibleToUser) return@firstOrNull false
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            text.contains(query) || desc.contains(query)
        } ?: return false

        val clickable = if (partialMatch.isClickable && partialMatch.isEnabled) {
            partialMatch
        } else {
            findClickableParent(partialMatch) ?: partialMatch
        }
        return clickNodeSafely(clickable)
    }

    private suspend fun typeTextIntoFocusedOrVisibleInput(text: String): Boolean {
        val root = safeRootInActiveWindow() ?: return false
        val nodes = collectNodes(root, maxDepth = 42)
        val target = nodes.firstOrNull {
            it.isVisibleToUser && it.isEnabled && it.isFocused &&
                (it.isEditable || it.className?.toString()?.contains("EditText", ignoreCase = true) == true)
        } ?: nodes.firstOrNull {
            it.isVisibleToUser && it.isEnabled &&
                (it.isEditable || it.className?.toString()?.contains("EditText", ignoreCase = true) == true)
        } ?: return false

        return applyTextToNode(target, text)
    }

    private fun scrollActiveScreen(direction: ScrollDirection): Boolean {
        val root = safeRootInActiveWindow()
        if (root != null) {
            val scrollableNodes = collectNodes(root, maxDepth = 36).filter {
                it.isVisibleToUser && it.isScrollable
            }
            val action = if (direction == ScrollDirection.DOWN) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            for (node in scrollableNodes) {
                try {
                    if (node.performAction(action)) {
                        return true
                    }
                } catch (_: Exception) {
                }
            }
        }
        return performScrollGesture(direction)
    }

    private fun performScrollGesture(direction: ScrollDirection): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        return try {
            val dm = resources.displayMetrics
            val centerX = dm.widthPixels / 2f
            val startY = if (direction == ScrollDirection.DOWN) dm.heightPixels * 0.72f else dm.heightPixels * 0.28f
            val endY = if (direction == ScrollDirection.DOWN) dm.heightPixels * 0.28f else dm.heightPixels * 0.72f

            val path = Path().apply {
                moveTo(centerX, startY)
                lineTo(centerX, endY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
                .build()
            dispatchGesture(gesture, null, mainHandler)
        } catch (e: Exception) {
            Log.e(TAG, "Scroll gesture failed", e)
            false
        }
    }

    private fun performGlobalNav(action: GlobalNavAction): Boolean {
        val globalAction = when (action) {
            GlobalNavAction.BACK -> GLOBAL_ACTION_BACK
            GlobalNavAction.HOME -> GLOBAL_ACTION_HOME
            GlobalNavAction.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalNavAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
        }
        return try {
            performGlobalAction(globalAction)
        } catch (e: Exception) {
            Log.e(TAG, "Global action $action failed", e)
            false
        }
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
        return hasWebView && nodes.any { isAiStudioPromptCandidate(it) }
    }

    private fun findPromptInputNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = collectNodes(root, maxDepth = 48)
        val candidates = nodes.filter { isAiStudioPromptCandidate(it) }
        if (candidates.isEmpty()) return null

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
            if (bounds.top > 400) score += 15
            score
        }
    }

    private fun isAiStudioPromptCandidate(node: AccessibilityNodeInfo): Boolean {
        if (!node.isVisibleToUser || !node.isEnabled) return false

        val viewId = node.viewIdResourceName.orEmpty().lowercase()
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

    private suspend fun applyTextToNode(node: AccessibilityNodeInfo, text: String): Boolean {
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Exception) {
        }

        val setTextSuccess = try {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (e: Exception) {
            Log.w(TAG, "ACTION_SET_TEXT failed, trying clipboard paste", e)
            false
        }

        if (setTextSuccess) {
            return true
        }

        return withContext(Dispatchers.Main) {
            try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("VoiceAgentInput", text))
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
        while (current != null && hops < 6) {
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

    private fun describeStep(step: AutomationStep): String {
        return when (step) {
            is AutomationStep.OpenApp -> "OPEN ${step.appQuery.uppercase()}"
            is AutomationStep.OpenUrlInChrome -> "OPEN AI STUDIO"
            is AutomationStep.WaitForApp -> "WAIT FOR APP"
            is AutomationStep.WaitForPageLoad -> "WAIT FOR PAGE"
            is AutomationStep.PlayFirstYouTubeVideo -> "PLAY FIRST VIDEO"
            is AutomationStep.InsertAiStudioPrompt -> "INSERT PROMPT"
            is AutomationStep.ClickAiStudioRun -> "CLICK RUN"
            is AutomationStep.ClickTextOnScreen -> "CLICK ${step.targetText}"
            is AutomationStep.TypeTextOnScreen -> "TYPE TEXT"
            is AutomationStep.ScrollScreen -> "SCROLL ${step.direction.name}"
            is AutomationStep.GlobalNavigation -> "NAV ${step.action.name}"
        }
    }

    companion object {
        private const val TAG = "AutomationA11yService"
        private const val MAX_NODES_TRAVERSED = 450

        @Volatile
        var isServiceConnected: Boolean = false
            private set
    }
}
