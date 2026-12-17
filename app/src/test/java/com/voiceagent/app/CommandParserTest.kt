package com.voiceagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    @Test
    fun `parses open chrome and ai studio with prompt`() {
        val result = CommandParser.parse("open chrome and ai studio explain quantum computing")
        assertTrue(result is ParsedCommand.OpenAiStudio)
        val cmd = result as ParsedCommand.OpenAiStudio
        assertEquals("explain quantum computing", cmd.prompt)
    }

    @Test
    fun `parses wake prefix and google ai studio variation`() {
        val result = CommandParser.parse("Hey agent open chrome and Google AI Studio ask write a haiku")
        assertTrue(result is ParsedCommand.OpenAiStudio)
        val cmd = result as ParsedCommand.OpenAiStudio
        assertEquals("write a haiku", cmd.prompt)
    }

    @Test
    fun `parses open ai studio without prompt`() {
        val result = CommandParser.parse("open chrome and ai studio")
        assertTrue(result is ParsedCommand.OpenAiStudio)
        val cmd = result as ParsedCommand.OpenAiStudio
        assertEquals("", cmd.prompt)
    }

    @Test
    fun `parses stop listening command`() {
        val result = CommandParser.parse("stop listening please")
        assertTrue(result is ParsedCommand.StopListening)
    }

    @Test
    fun `returns unknown for unrelated speech`() {
        val result = CommandParser.parse("what is the weather outside")
        assertTrue(result is ParsedCommand.Unknown)
    }
}
