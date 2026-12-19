package com.voiceagent.app

sealed class ParsedCommand {
    data class ExecuteQueue(
        val steps: List<AutomationStep>,
        val intentSummary: String,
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

    // Maps common Devanagari Hindi voice words (from hi-IN SpeechRecognizer) to canonical Hinglish tokens
    private val devanagariReplacements = listOf(
        "\u092f\u0942\u091f\u094d\u092f\u0942\u092c" to "youtube",
        "\u0915\u094d\u0930\u094b\u092e" to "chrome",
        "\u0917\u0942\u0917\u0932" to "google",
        "\u090f\u0906\u0908" to "ai",
        "\u0938\u094d\u091f\u0942\u0921\u093f\u092f\u094b" to "studio",
        "\u0938\u0947\u091f\u093f\u0902\u0917\u094d\u0938" to "settings",
        "\u0938\u0947\u091f\u093f\u0902\u0917" to "settings",
        "\u0935\u094d\u0939\u093e\u091f\u094d\u0938\u090f\u092a" to "whatsapp",
        "\u0916\u094b\u0932\u094b" to "kholo",
        "\u0916\u094b\u0932\u0947\u0902" to "kholo",
        "\u091a\u0932\u093e\u0913" to "chalao",
        "\u091a\u0932\u093e\u090f\u0902" to "chalao",
        "\u092a\u0939\u0932\u0940" to "pehli",
        "\u092a\u0939\u0932\u093e" to "pehla",
        "\u0935\u0940\u0921\u093f\u092f\u094b" to "video",
        "\u092a\u094d\u0930\u0949\u092e\u094d\u092a\u094d\u091f" to "prompt",
        "\u0921\u093e\u0932\u094b" to "dalo",
        "\u0932\u093f\u0916\u094b" to "likho",
        "\u0914\u0930" to "aur",
        "\u092e\u0947\u0902" to "mein",
        "\u092a\u0930" to "par",
        "\u092b\u093f\u0930" to "phir",
        "\u0928\u0940\u091a\u0947" to "neeche",
        "\u090a\u092a\u0930" to "upar",
        "\u0938\u094d\u0915\u094d\u0930\u0949\u0932" to "scroll",
        "\u0935\u093e\u092a\u0938" to "wapas",
        "\u092a\u0940\u091b\u0947" to "peeche",
        "\u0939\u094b\u092e" to "home",
        "\u0915\u094d\u0932\u093f\u0915" to "click",
        "\u0926\u092c\u093e\u0913" to "dabao",
        "\u092c\u0902\u0926" to "band",
        "\u0938\u0941\u0928\u0928\u093e" to "sunna",
        "\u0915\u0930\u094b" to "karo",
        "\u091c\u093e\u0913" to "jao",
        "\u0938\u094d\u0915\u094d\u0930\u0940\u0928" to "screen",
        "\u0930\u0940\u0938\u0947\u0902\u091f" to "recents"
    ).sortedByDescending { it.first.length }

    private val stopPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?stop\s+listening(?:\s+please)?$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?stop\s+voice\s+agent$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?sunna\s+band\s+karo$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?voice\s+agent\s+band\s+karo$""", RegexOption.IGNORE_CASE)
    )

    private val aiStudioPatterns = listOf(
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?(?:open\s+)?chrome\s+(?:mein\s+|me\s+|par\s+|and\s+|to\s+|search\s+)?(?:google\s+)?ai\s*studio(?:\s+(?:kholo|open\s+karo))?(?:\s+(?:aur|and))?(?:\s+(?:search|ask|type|write|enter|run|dalo|likho))?(?:\s+prompt)?(?:\s+(?:dalo|likho|type\s+karo|enter\s+karo|karo))?[\s,:\-]*(.*)$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?(?:open\s+)?(?:google\s+)?ai\s*studio(?:\s+(?:kholo|open\s+karo))?(?:\s+(?:in\s+chrome|chrome\s+mein))?(?:\s+(?:aur|and))?(?:\s+(?:ask|type|write|enter|run|prompt|dalo|likho))?(?:\s+prompt)?(?:\s+(?:dalo|likho))?[\s,:\-]*(.*)$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?(?:ask|prompt|run\s+in)\s+(?:google\s+)?ai\s*studio[\s,:\-]*(.*)$""",
            RegexOption.IGNORE_CASE
        )
    )

    private val youTubeFirstVideoPatterns = listOf(
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?open\s+youtube\s+(?:and\s+)?play\s+(?:the\s+)?(?:first|1st|top)\s+video.*$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?youtube\s+(?:kholo|open\s+karo)\s+(?:aur|and)\s+(?:pehli|pehla|first|1st)\s+video\s+(?:chalao|play\s+karo|lagao).*$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?play\s+(?:the\s+)?(?:first|1st|top)\s+(?:youtube\s+)?video$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^(?:hey\s+agent\s+|agent\s+)?(?:pehli|pehla)\s+video\s+(?:chalao|play\s+karo)$""",
            RegexOption.IGNORE_CASE
        )
    )

    private val openAppPrefixPattern = Regex(
        """^(?:hey\s+agent\s+|agent\s+)?(?:open|launch|start)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val openAppSuffixPattern = Regex(
        """^(?:hey\s+agent\s+|agent\s+)?(.+?)\s+(?:kholo|open\s+karo|launch\s+karo|chalu\s+karo)$""",
        RegexOption.IGNORE_CASE
    )

    private val clickPrefixPattern = Regex(
        """^(?:hey\s+agent\s+|agent\s+)?(?:click|tap|press|select)\s+(?:on\s+)?(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val clickSuffixPattern = Regex(
        """^(?:hey\s+agent\s+|agent\s+)?(.+?)\s+(?:par\s+click\s+karo|pe\s+click\s+karo|click\s+karo|dabao)$""",
        RegexOption.IGNORE_CASE
    )

    private val typePrefixPattern = Regex(
        """^(?:hey\s+agent\s+|agent\s+)?(?:type|write|enter\s+text|likho|type\s+karo)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val scrollDownPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?scroll\s+down$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?neeche\s+(?:scroll\s+karo|jao|karo)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?scroll\s+neeche(?:\s+karo)?$""", RegexOption.IGNORE_CASE)
    )

    private val scrollUpPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?scroll\s+up$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?upar\s+(?:scroll\s+karo|jao|karo)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?scroll\s+upar(?:\s+karo)?$""", RegexOption.IGNORE_CASE)
    )

    private val backPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:go\s+back|back|navigate\s+back)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:peeche\s+jao|wapas\s+jao|back\s+jao|peeche)$""", RegexOption.IGNORE_CASE)
    )

    private val homePatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:go\s+home|home|home\s+screen|go\s+to\s+home)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:home\s+par\s+jao|home\s+jao|home\s+screen\s+par\s+jao)$""", RegexOption.IGNORE_CASE)
    )

    private val recentsPatterns = listOf(
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:open\s+recents|recent\s+apps|recents|show\s+recents)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey\s+agent\s+|agent\s+)?(?:recents\s+kholo|recent\s+apps\s+kholo)$""", RegexOption.IGNORE_CASE)
    )

    fun parse(rawTranscript: String?, autoClickRun: Boolean = true): ParsedCommand {
        val original = rawTranscript?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        if (original.isEmpty()) {
            return ParsedCommand.Unknown("")
        }

        val normalized = normalizeTranscript(original)

        if (stopPatterns.any { it.matches(normalized) }) {
            return ParsedCommand.StopListening(rawCommand = original)
        }

        // Preserve full AI Studio prompt text even if the prompt itself contains "then"
        parseAiStudioOrYouTube(normalized, autoClickRun)?.let { directSteps ->
            return ParsedCommand.ExecuteQueue(
                steps = directSteps,
                intentSummary = summarizeSteps(directSteps),
                rawCommand = original
            )
        }

        // Split sequential compound commands ("and then", "then", "aur phir", "phir")
        val clauses = normalized
            .split(Regex("""\s+(?:and\s+then|then|aur\s+phir|phir)\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (clauses.size > 1) {
            val combinedSteps = mutableListOf<AutomationStep>()
            for (clause in clauses) {
                val clauseSteps = parseSingleClause(clause, autoClickRun) ?: emptyList()
                combinedSteps.addAll(clauseSteps)
            }
            if (combinedSteps.isNotEmpty()) {
                return ParsedCommand.ExecuteQueue(
                    steps = combinedSteps,
                    intentSummary = summarizeSteps(combinedSteps),
                    rawCommand = original
                )
            }
        }

        parseSingleClause(normalized, autoClickRun)?.let { singleSteps ->
            return ParsedCommand.ExecuteQueue(
                steps = singleSteps,
                intentSummary = summarizeSteps(singleSteps),
                rawCommand = original
            )
        }

        return ParsedCommand.Unknown(rawCommand = original)
    }

    private fun parseAiStudioOrYouTube(
        clause: String,
        autoClickRun: Boolean
    ): List<AutomationStep>? {
        for (pattern in aiStudioPatterns) {
            val match = pattern.matchEntire(clause)
            if (match != null) {
                val prompt = match.groupValues.getOrNull(1)?.trim().orEmpty()
                val steps = mutableListOf<AutomationStep>(
                    AutomationStep.OpenUrlInChrome(AppLauncherHelper.AI_STUDIO_URL),
                    AutomationStep.WaitForPageLoad(2200L)
                )
                if (prompt.isNotEmpty()) {
                    steps.add(AutomationStep.InsertAiStudioPrompt(prompt))
                    if (autoClickRun) {
                        steps.add(AutomationStep.ClickAiStudioRun)
                    }
                }
                return steps
            }
        }

        if (youTubeFirstVideoPatterns.any { it.matches(clause) }) {
            return if (clause.contains("youtube", ignoreCase = true)) {
                listOf(
                    AutomationStep.OpenApp("YouTube", AppLauncherHelper.YOUTUBE_PACKAGE),
                    AutomationStep.WaitForApp(AppLauncherHelper.YOUTUBE_PACKAGE, 1800L),
                    AutomationStep.PlayFirstYouTubeVideo()
                )
            } else {
                listOf(AutomationStep.PlayFirstYouTubeVideo())
            }
        }

        return null
    }

    private fun parseSingleClause(
        clause: String,
        autoClickRun: Boolean
    ): List<AutomationStep>? {
        parseAiStudioOrYouTube(clause, autoClickRun)?.let { return it }
        // 1. Chrome + Google AI Studio + Prompt + Run
        for (pattern in aiStudioPatterns) {
            val match = pattern.matchEntire(clause)
            if (match != null) {
                val prompt = match.groupValues.getOrNull(1)?.trim().orEmpty()
                val steps = mutableListOf<AutomationStep>(
                    AutomationStep.OpenUrlInChrome(AppLauncherHelper.AI_STUDIO_URL),
                    AutomationStep.WaitForPageLoad(2200L)
                )
                if (prompt.isNotEmpty()) {
                    steps.add(AutomationStep.InsertAiStudioPrompt(prompt))
                    if (autoClickRun) {
                        steps.add(AutomationStep.ClickAiStudioRun)
                    }
                }
                return steps
            }
        }

        // 2. YouTube + First Video
        if (youTubeFirstVideoPatterns.any { it.matches(clause) }) {
            return if (clause.contains("youtube", ignoreCase = true)) {
                listOf(
                    AutomationStep.OpenApp("YouTube", AppLauncherHelper.YOUTUBE_PACKAGE),
                    AutomationStep.WaitForApp(AppLauncherHelper.YOUTUBE_PACKAGE, 1800L),
                    AutomationStep.PlayFirstYouTubeVideo()
                )
            } else {
                listOf(AutomationStep.PlayFirstYouTubeVideo())
            }
        }

        // 3. Scroll Up / Down
        if (scrollDownPatterns.any { it.matches(clause) }) {
            return listOf(AutomationStep.ScrollScreen(ScrollDirection.DOWN))
        }
        if (scrollUpPatterns.any { it.matches(clause) }) {
            return listOf(AutomationStep.ScrollScreen(ScrollDirection.UP))
        }

        // 4. Global Navigation (Back, Home, Recents)
        if (backPatterns.any { it.matches(clause) }) {
            return listOf(AutomationStep.GlobalNavigation(GlobalNavAction.BACK))
        }
        if (homePatterns.any { it.matches(clause) }) {
            return listOf(AutomationStep.GlobalNavigation(GlobalNavAction.HOME))
        }
        if (recentsPatterns.any { it.matches(clause) }) {
            return listOf(AutomationStep.GlobalNavigation(GlobalNavAction.RECENTS))
        }

        // 5. Click Text on Screen
        clickPrefixPattern.matchEntire(clause)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return listOf(AutomationStep.ClickTextOnScreen(target))
            }
        }
        clickSuffixPattern.matchEntire(clause)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return listOf(AutomationStep.ClickTextOnScreen(target))
            }
        }

        // 6. Type Text on Screen
        typePrefixPattern.matchEntire(clause)?.let { match ->
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) {
                return listOf(AutomationStep.TypeTextOnScreen(text))
            }
        }

        // 7. Open Any App
        openAppPrefixPattern.matchEntire(clause)?.let { match ->
            val appName = match.groupValues[1].trim()
            if (appName.isNotEmpty()) {
                return listOf(
                    AutomationStep.OpenApp(appName),
                    AutomationStep.WaitForApp(delayMs = 1400L)
                )
            }
        }
        openAppSuffixPattern.matchEntire(clause)?.let { match ->
            val appName = match.groupValues[1].trim()
            if (appName.isNotEmpty()) {
                return listOf(
                    AutomationStep.OpenApp(appName),
                    AutomationStep.WaitForApp(delayMs = 1400L)
                )
            }
        }

        return null
    }

    internal fun normalizeTranscript(input: String): String {
        var result = input.lowercase().trim()
        for ((devanagari, latin) in devanagariReplacements) {
            result = result.replace(devanagari, " $latin ")
        }
        return result.replace(Regex("""\s+"""), " ").trim()
    }

    fun summarizeSteps(steps: List<AutomationStep>): String {
        return steps.joinToString(" -> ") { step ->
            when (step) {
                is AutomationStep.OpenApp -> "OPEN(${step.appQuery})"
                is AutomationStep.OpenUrlInChrome -> "CHROME(AI_STUDIO)"
                is AutomationStep.WaitForApp -> "WAIT_APP"
                is AutomationStep.WaitForPageLoad -> "WAIT_PAGE"
                is AutomationStep.PlayFirstYouTubeVideo -> "YT_PLAY_FIRST"
                is AutomationStep.InsertAiStudioPrompt -> "TYPE_PROMPT"
                is AutomationStep.ClickAiStudioRun -> "CLICK_RUN"
                is AutomationStep.ClickTextOnScreen -> "CLICK(${step.targetText})"
                is AutomationStep.TypeTextOnScreen -> "TYPE_TEXT"
                is AutomationStep.ScrollScreen -> "SCROLL_${step.direction.name}"
                is AutomationStep.GlobalNavigation -> "NAV_${step.action.name}"
            }
        }
    }
}
