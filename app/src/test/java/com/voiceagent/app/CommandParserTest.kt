package com.voiceagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    @Test
    fun `parses english youtube first video command`() {
        val result = CommandParser.parse("Open YouTube and play the first video")
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(3, queue.steps.size)
        assertTrue(queue.steps[0] is AutomationStep.OpenApp)
        assertTrue(queue.steps[1] is AutomationStep.WaitForApp)
        assertTrue(queue.steps[2] is AutomationStep.PlayFirstYouTubeVideo)
    }

    @Test
    fun `parses hinglish youtube first video command`() {
        val result = CommandParser.parse("YouTube kholo aur pehli video chalao")
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(3, queue.steps.size)
        assertTrue(queue.steps[0] is AutomationStep.OpenApp)
        assertTrue(queue.steps[2] is AutomationStep.PlayFirstYouTubeVideo)
    }

    @Test
    fun `parses devanagari hindi youtube first video command`() {
        val result = CommandParser.parse("\u092f\u0942\u091f\u094d\u092f\u0942\u092c \u0916\u094b\u0932\u094b \u0914\u0930 \u092a\u0939\u0932\u0940 \u0935\u0940\u0921\u093f\u092f\u094b \u091a\u0932\u093e\u0913")
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(3, queue.steps.size)
        assertTrue(queue.steps[2] is AutomationStep.PlayFirstYouTubeVideo)
    }

    @Test
    fun `parses english chrome ai studio prompt command`() {
        val result = CommandParser.parse(
            "Open Chrome search Google AI Studio and type prompt explain neural networks"
        )
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(4, queue.steps.size)
        assertTrue(queue.steps[0] is AutomationStep.OpenUrlInChrome)
        assertTrue(queue.steps[1] is AutomationStep.WaitForPageLoad)
        val promptStep = queue.steps[2] as AutomationStep.InsertAiStudioPrompt
        assertEquals("explain neural networks", promptStep.prompt)
        assertTrue(queue.steps[3] is AutomationStep.ClickAiStudioRun)
    }

    @Test
    fun `parses hinglish chrome ai studio prompt command`() {
        val result = CommandParser.parse(
            "Chrome mein Google AI Studio kholo aur prompt dalo write a kotlin coroutine example"
        )
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(4, queue.steps.size)
        val promptStep = queue.steps[2] as AutomationStep.InsertAiStudioPrompt
        assertEquals("write a kotlin coroutine example", promptStep.prompt)
        assertTrue(queue.steps[3] is AutomationStep.ClickAiStudioRun)
    }

    @Test
    fun `parses navigation and scroll commands in english and hindi`() {
        val scrollDown = CommandParser.parse("Scroll down") as ParsedCommand.ExecuteQueue
        assertEquals(
            AutomationStep.ScrollScreen(ScrollDirection.DOWN),
            scrollDown.steps.first()
        )

        val scrollUpHi = CommandParser.parse("\u090a\u092a\u0930 \u0938\u094d\u0915\u094d\u0930\u0949\u0932 \u0915\u0930\u094b") as ParsedCommand.ExecuteQueue
        assertEquals(
            AutomationStep.ScrollScreen(ScrollDirection.UP),
            scrollUpHi.steps.first()
        )

        val backHi = CommandParser.parse("Wapas jao") as ParsedCommand.ExecuteQueue
        assertEquals(
            AutomationStep.GlobalNavigation(GlobalNavAction.BACK),
            backHi.steps.first()
        )

        val homeEn = CommandParser.parse("Home") as ParsedCommand.ExecuteQueue
        assertEquals(
            AutomationStep.GlobalNavigation(GlobalNavAction.HOME),
            homeEn.steps.first()
        )
    }

    @Test
    fun `parses compound multi-step command`() {
        val result = CommandParser.parse("Open Settings and then scroll down")
        assertTrue(result is ParsedCommand.ExecuteQueue)
        val queue = result as ParsedCommand.ExecuteQueue
        assertEquals(3, queue.steps.size)
        assertTrue(queue.steps[0] is AutomationStep.OpenApp)
        assertTrue(queue.steps[2] is AutomationStep.ScrollScreen)
    }

    @Test
    fun `parses stop listening in english and hinglish`() {
        assertTrue(CommandParser.parse("Stop listening") is ParsedCommand.StopListening)
        assertTrue(CommandParser.parse("Sunna band karo") is ParsedCommand.StopListening)
    }
}
