package com.example.model

import com.example.data.local.QuestionProgressEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.text.Normalizer

object QuestionEvaluation {

    private val externalXmlRegex = Regex("""\[sampleXML/[^\]]+\]""", RegexOption.IGNORE_CASE)
    private val digitsRegex = Regex("""\d+""")
    private val numericEntityRegex = Regex("""&#(x?[0-9a-fA-F]+);""")
    private val examIdCleanRegex = Regex("""[^a-z0-9_\-]""")
    private val moshi: Moshi = Moshi.Builder().build()

    fun buildQuestionBank(
        rawEn: List<RawQuestionEn>,
        rawEs: List<RawQuestionEs> = emptyList(),
        examId: String = "ace",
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
            val hasExplicitAccepted = itemEn.acceptedAnswers.any { it.isNotBlank() }
            val isNoVotes = itemEn.noVotes ||
                (votes.isEmpty() && !hasExplicitAccepted) ||
                (votes.isNotEmpty() && maxVotes <= 0 && !hasExplicitAccepted)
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

            val topWinnerKey = sortedVotes.firstOrNull()?.key?.trim()?.uppercase().orEmpty()
            val normalizedAccepted = if (hasExplicitAccepted) {
                itemEn.acceptedAnswers.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            } else {
                listOf(topWinnerKey).filter { it.isNotEmpty() }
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
            examId = examId,
            eligibleQuestions = eligible,
            questionsByNumber = eligible.associateBy { it.number },
            excludedQuestions = excluded.sortedBy { it.number },
            totalRawCount = rawEn.size,
            hasSpanishTranslation = rawEs.isNotEmpty(),
        )
    }

    fun parseCommentsJson(jsonText: String): Map<Int, List<QuestionComment>> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val listType = Types.newParameterizedType(List::class.java, RawQuestionComment::class.java)
        val mapType = Types.newParameterizedType(Map::class.java, String::class.java, listType)
        val adapter = moshi.adapter<Map<String, List<RawQuestionComment>>>(mapType)
        val rawMap = adapter.fromJson(trimmed).orEmpty()
        val result = LinkedHashMap<Int, List<QuestionComment>>(rawMap.size)
        for ((key, items) in rawMap) {
            val qNum = key.trim().toIntOrNull() ?: continue
            val mapped = items.mapIndexed { idx, raw ->
                val count = parseUpvotesCount(raw.upvotes)
                QuestionComment(
                    id = raw.id.ifBlank { "${qNum}_$idx" },
                    author = raw.author.ifBlank { "Anónimo" },
                    date = raw.date.trim(),
                    text = unescapeHtmlEntities(raw.text).trim(),
                    selectedAnswers = raw.selected.map { it.trim().uppercase() }.filter { it.isNotEmpty() },
                    upvotesCount = count,
                    upvotesLabel = raw.upvotes.trim().ifBlank { "$count" },
                    isReply = raw.reply,
                )
            }
            result[qNum] = mapped
        }
        return result
    }

    fun parseUpvotesCount(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return digitsRegex.find(raw)?.value?.toIntOrNull() ?: 0
    }

    fun unescapeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        var text = input
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        text = numericEntityRegex.replace(text) { match ->
            val codeRaw = match.groupValues[1]
            val codePoint = if (codeRaw.startsWith("x", ignoreCase = true)) {
                codeRaw.substring(1).toIntOrNull(16)
            } else {
                codeRaw.toIntOrNull(10)
            }
            if (codePoint != null && codePoint in 1..0x10FFFF) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
        return text.replace("&amp;", "&")
    }

    fun sanitizeExamId(raw: String): String {
        val cleaned = raw.trim()
            .lowercase()
            .replace(Regex("""[\s.]+"""), "_")
            .replace(examIdCleanRegex, "")
            .trim('_')
            .take(40)
        return cleaned.ifBlank { "exam_${System.currentTimeMillis().toString().takeLast(6)}" }
    }

    fun normalizeExamTitle(raw: String): String {
        val nfd = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
        val noDiacritics = Regex("""\p{InCombiningDiacriticalMarks}+""").replace(nfd, "")
        return noDiacritics
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }

    fun findMatchingBundledExam(
        customExam: ExamCatalogEntry,
        bundledCatalog: List<ExamCatalogEntry>,
    ): ExamCatalogEntry? {
        val customId = customExam.id.trim().lowercase()
        bundledCatalog.firstOrNull { it.id.trim().lowercase() == customId }?.let { return it }

        val customCode = customExam.shortCode.trim().lowercase()
        val customTitle = normalizeExamTitle(customExam.title)
        if (customCode.isEmpty() || customTitle.isEmpty()) return null

        return bundledCatalog.firstOrNull { b ->
            b.shortCode.trim().lowercase() == customCode &&
                normalizeExamTitle(b.title) == customTitle
        }
    }

    fun deduplicateExamList(
        bundledCatalog: List<ExamCatalogEntry>,
        customExams: List<ExamCatalogEntry>,
    ): List<ExamCatalogEntry> {
        val bundledIds = bundledCatalog.map { it.id.trim().lowercase() }.toSet()
        val filteredCustom = customExams.filter { c ->
            val cid = c.id.trim().lowercase()
            cid.isNotEmpty() &&
                cid !in bundledIds &&
                findMatchingBundledExam(c, bundledCatalog) == null
        }
        return bundledCatalog + filteredCustom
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

    fun normalizeTopicId(raw: String?): String =
        raw?.trim().orEmpty().ifBlank { "1" }

    fun extractAvailableTopics(questions: List<QuestionItem>): List<String> =
        questions.map { normalizeTopicId(it.topic) }
            .distinct()
            .sortedWith(
                compareBy<String>(
                    { it.toIntOrNull() ?: Int.MAX_VALUE },
                    { it },
                )
            )

    fun filterQuestionsByTopics(
        questions: List<QuestionItem>,
        selectedTopics: Set<String>,
    ): List<QuestionItem> {
        if (selectedTopics.isEmpty()) return questions
        val normalized = selectedTopics.map(::normalizeTopicId).toSet()
        return questions.filter { normalizeTopicId(it.topic) in normalized }
    }

    fun selectQuestionsForSession(
        candidatePool: List<QuestionItem>,
        selectionType: SelectionType,
        requestedCount: Int,
        shuffleAllQuestions: Boolean,
        recentFirst: Boolean = false,
        randomizeSelection: Boolean = true,
        shuffler: (List<QuestionItem>) -> List<QuestionItem> = { it.shuffled() },
    ): List<QuestionItem> {
        if (candidatePool.isEmpty()) return emptyList()
        val orderedPool = if (recentFirst) {
            candidatePool.sortedByDescending { it.number }
        } else {
            candidatePool.sortedBy { it.number }
        }
        return when (selectionType) {
            SelectionType.ALL_QUESTIONS -> {
                if (shuffleAllQuestions) shuffler(orderedPool) else orderedPool
            }
            SelectionType.RANDOM -> {
                val capped = requestedCount.coerceIn(1, orderedPool.size)
                if (recentFirst) {
                    if (randomizeSelection) {
                        val windowSize = (capped * 2).coerceAtMost(orderedPool.size)
                        shuffler(orderedPool.take(windowSize)).take(capped)
                    } else {
                        orderedPool.take(capped)
                    }
                } else {
                    if (randomizeSelection) shuffler(orderedPool).take(capped) else orderedPool.take(capped)
                }
            }
        }
    }
}
