package com.example.model

import com.example.data.local.QuestionProgressEntity

object QuestionEvaluation {

    private val externalXmlRegex = Regex("""\[sampleXML/[^\]]+\]""", RegexOption.IGNORE_CASE)

    fun buildQuestionBank(
        rawEn: List<RawQuestionEn>,
        rawEs: List<RawQuestionEs>,
    ): QuestionBankSummary {
        val esByNumber = rawEs.associateBy { it.number }
        val eligible = mutableListOf<QuestionItem>()
        val excluded = mutableListOf<ExcludedQuestionInfo>()

        for (itemEn in rawEn.sortedBy { it.number }) {
            val votes = itemEn.community
            val sortedVotes = votes.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })

            val maxVotes = sortedVotes.firstOrNull()?.value ?: 0
            val topCount = sortedVotes.count { it.value == maxVotes && maxVotes > 0 }
            val isNoVotes = itemEn.noVotes || votes.isEmpty() || maxVotes <= 0
            val isTie = !isNoVotes && (itemEn.hasTie || topCount > 1)

            if (isNoVotes) {
                excluded += ExcludedQuestionInfo(
                    number = itemEn.number,
                    reason = ExclusionReason.NO_VOTES,
                    summaryVotes = "Sin votos",
                )
                continue
            }

            if (isTie) {
                val tieSummary = sortedVotes
                    .filter { it.value == maxVotes }
                    .joinToString(" vs ") { "${it.key}:${it.value}" }
                excluded += ExcludedQuestionInfo(
                    number = itemEn.number,
                    reason = ExclusionReason.TIE,
                    summaryVotes = tieSummary,
                )
                continue
            }

            val topWinnerKey = sortedVotes.first().key.trim().uppercase()
            val normalizedAccepted = if (itemEn.acceptedAnswers.isNotEmpty()) {
                itemEn.acceptedAnswers.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            } else {
                listOf(topWinnerKey)
            }

            val totalVotes = sortedVotes.sumOf { it.value }.coerceAtLeast(1)
            val voteModels = sortedVotes.map { (key, count) ->
                val cleanKey = key.trim().uppercase()
                CommunityVote(
                    answerKey = cleanKey,
                    votes = count,
                    sharePercent = count.toFloat() / totalVotes.toFloat(),
                    isTopWinner = cleanKey == topWinnerKey || cleanKey in normalizedAccepted,
                )
            }

            val itemEs = esByNumber[itemEn.number]
            val esChoiceMap = itemEs?.choices?.associateBy { it.key.trim().uppercase() }.orEmpty()
            val mergedChoices = itemEn.choices.map { chEn ->
                val cleanKey = chEn.key.trim().uppercase()
                QuestionChoice(
                    key = cleanKey,
                    textEn = chEn.text.trim(),
                    textEs = esChoiceMap[cleanKey]?.text?.trim().orEmpty().ifBlank { chEn.text.trim() },
                )
            }

            val expectedLen = normalizedAccepted.maxOfOrNull { it.length }?.coerceAtLeast(1) ?: 1
            val mentionsChooseTwo = itemEn.text.contains("choose two", ignoreCase = true)
            val hasMultiPromptSingleVoteNote = mentionsChooseTwo && expectedLen == 1

            eligible += QuestionItem(
                number = itemEn.number,
                topic = itemEn.topic,
                sourceUrl = itemEn.sourceUrl,
                textEn = itemEn.text.trim(),
                textEs = itemEs?.text?.trim().orEmpty().ifBlank { itemEn.text.trim() },
                choices = mergedChoices,
                communityVotes = voteModels,
                totalCommunityVotes = sortedVotes.sumOf { it.value },
                acceptedAnswers = normalizedAccepted,
                primaryWinnerAnswer = normalizedAccepted.firstOrNull() ?: topWinnerKey,
                commentsCount = itemEn.commentsCount,
                requiredSelectionCount = expectedLen,
                hasExternalDiagramPlaceholder = externalXmlRegex.containsMatchIn(itemEn.text),
                hasMultiPromptSingleVoteNote = hasMultiPromptSingleVoteNote,
            )
        }

        return QuestionBankSummary(
            eligibleQuestions = eligible,
            questionsByNumber = eligible.associateBy { it.number },
            excludedQuestions = excluded.sortedBy { it.number },
            totalRawCount = rawEn.size,
        )
    }

    fun normalizeSelection(letters: Collection<String>): String =
        letters.map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .joinToString("")

    fun selectionToSet(normalized: String?): Set<String> =
        normalized.orEmpty()
            .trim()
            .uppercase()
            .map { it.toString() }
            .toSet()

    fun isSelectionCorrect(question: QuestionItem, selectedNormalized: String?): Boolean {
        val clean = normalizeSelection(selectionToSet(selectedNormalized))
        if (clean.isEmpty()) return false
        return question.acceptedAnswers.any { accepted ->
            normalizeSelection(selectionToSet(accepted)) == clean
        }
    }

    fun isInFailedPool(progress: QuestionProgressEntity?): Boolean {
        if (progress == null) return false
        val override = parseManualOverride(progress.manualOverride)
        if (override == ManualOverride.FORCED_FAILED) return true
        if (override == ManualOverride.FORCED_CORRECT) return false
        val status = parseStatus(progress.currentStatus)
        return progress.everFailed || status == QuestionOutcomeStatus.FAILED
    }

    fun isUnanswered(progress: QuestionProgressEntity?): Boolean {
        if (progress == null) return true
        val override = parseManualOverride(progress.manualOverride)
        val status = parseStatus(progress.currentStatus)
        return progress.attempts == 0 &&
            override == ManualOverride.NONE &&
            status == QuestionOutcomeStatus.UNSEEN
    }

    fun effectiveStatus(progress: QuestionProgressEntity?): QuestionOutcomeStatus {
        if (progress == null) return QuestionOutcomeStatus.UNSEEN
        return when (parseManualOverride(progress.manualOverride)) {
            ManualOverride.FORCED_FAILED -> QuestionOutcomeStatus.FAILED
            ManualOverride.FORCED_CORRECT -> QuestionOutcomeStatus.CORRECT
            ManualOverride.NONE -> parseStatus(progress.currentStatus)
        }
    }

    fun parseManualOverride(raw: String?): ManualOverride =
        ManualOverride.entries.firstOrNull { it.name == raw } ?: ManualOverride.NONE

    fun parseStatus(raw: String?): QuestionOutcomeStatus =
        QuestionOutcomeStatus.entries.firstOrNull { it.name == raw } ?: QuestionOutcomeStatus.UNSEEN
}
