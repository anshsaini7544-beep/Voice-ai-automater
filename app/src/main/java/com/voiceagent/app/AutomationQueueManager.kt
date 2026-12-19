package com.voiceagent.app

import java.util.concurrent.atomic.AtomicLong

data class AutomationTaskSequence(
    val id: Long,
    val sourceCommand: String,
    val steps: List<AutomationStep>,
    val createdAtMs: Long = System.currentTimeMillis()
)

object AutomationQueueManager {
    private const val SEQUENCE_TTL_MS = 45_000L
    private val sequenceIdGenerator = AtomicLong(0L)

    @Volatile
    private var activeSequence: AutomationTaskSequence? = null

    @Volatile
    private var onQueueAvailableListener: (() -> Unit)? = null

    fun setOnQueueAvailableListener(listener: (() -> Unit)?) {
        onQueueAvailableListener = listener
    }

    fun enqueue(sourceCommand: String, steps: List<AutomationStep>): Long {
        if (steps.isEmpty()) return -1L
        val id = sequenceIdGenerator.incrementAndGet()
        activeSequence = AutomationTaskSequence(
            id = id,
            sourceCommand = sourceCommand,
            steps = steps.toList(),
            createdAtMs = System.currentTimeMillis()
        )
        AgentStateBus.updateQueueStatus("QUEUED (${steps.size} STEPS)")
        onQueueAvailableListener?.invoke()
        return id
    }

    fun peekValidSequence(): AutomationTaskSequence? {
        val current = activeSequence ?: return null
        val age = System.currentTimeMillis() - current.createdAtMs
        if (age > SEQUENCE_TTL_MS) {
            activeSequence = null
            AgentStateBus.updateQueueStatus("IDLE")
            return null
        }
        return current
    }

    fun consumeIfMatching(sequenceId: Long) {
        val current = activeSequence
        if (current != null && current.id == sequenceId) {
            activeSequence = null
        }
    }

    fun clear() {
        activeSequence = null
        AgentStateBus.updateQueueStatus("IDLE")
    }
}
