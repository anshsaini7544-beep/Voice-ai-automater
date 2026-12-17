package com.voiceagent.app

sealed class ParsedCommand {
    data class OpenAiStudio(
        val prompt: String,
        val rawCommand: String
    ) : ParsedCommand()

    data class StopListening(
        val rawCommand: String
    ) : ParsedCommand()

    data class Unknown(
        val rawCommand: String
    ) : ParsedCommand()
}

object CommandParser {

    private val aiStudioTriggerPatterns = listOf(
        Regex(
            pattern = """^(?:hey\s+agent\s+|agent\s+)?open\s+chrome\s+(?:and\s+)?(?:google\s+)?ai\s*studio(?:\s+(?:and\s+)?(?:ask|type|write|run|prompt))?[\s,:\-]*(.*)$""",
            option = RegexOption.IGNORE_CASE
        ),
        Regex(
            pattern = """^(?:hey\s+agent\s+|agent\s+)?open\s+(?:google\s+)?ai\s*studio(?:\s+(?:in\s+chrome)?(?:\s+(?:and\s+)?(?:ask|type|write|run|prompt))?)?[\s,:\-]*(.*)$""",
            option = RegexOption.IGNORE_CASE
        ),
        Regex(
            pattern = """^(?:hey\s+agent\s+|agent\s+)?(?:ask|prompt|run\s+in)\s+(?:google\s+)?ai\s*studio[\s,:\-]*(.*)$""",
            option = RegexOption.IGNORE_CASE
        ),
        Regex(
            pattern = """^(?:hey\s+agent\s+|agent\s+)?ai\s*studio[\s,:\-]+(.+)$""",
            option = RegexOption.IGNORE_CASE
        )
    )

    private val stopPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?stop\s+listening(?:\s+please)?$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?stop\s+voice\s+agent$""", RegexOption.IGNORE_CASE)
    )

    fun parse(rawTranscript: String?): ParsedCommand {
        val cleaned = rawTranscript
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            .orEmpty()

        if (cleaned.isEmpty()) {
            return ParsedCommand.Unknown("")
        }

        if (stopPatterns.any { it.matches(cleaned) }) {
            return ParsedCommand.StopListening(rawCommand = cleaned)
        }

        for (pattern in aiStudioTriggerPatterns) {
            val match = pattern.matchEntire(cleaned)
            if (match != null) {
                val extractedPrompt = match.groupValues.getOrNull(1)?.trim().orEmpty()
                return ParsedCommand.OpenAiStudio(
                    prompt = extractedPrompt,
                    rawCommand = cleaned
                )
            }
        }

        return ParsedCommand.Unknown(rawCommand = cleaned)
    }

    fun intentLabel(command: ParsedCommand): String {
        return when (command) {
            is ParsedCommand.OpenAiStudio -> {
                if (command.prompt.isBlank()) {
                    "OPEN_AI_STUDIO (NO_PROMPT)"
                } else {
                    "OPEN_AI_STUDIO -> \"${command.prompt.take(48)}\""
                }
            }
            is ParsedCommand.StopListening -> "STOP_LISTENING"
            is ParsedCommand.Unknown -> "UNRECOGNIZED"
        }
    }
}
