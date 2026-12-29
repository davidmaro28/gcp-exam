package com.example.model

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ExamCatalogEntry(
    val id: String = "",
    val shortCode: String = "",
    val title: String = "",
    val provider: String = "",
    val description: String = "",
    val primaryLanguage: String = "EN",
    val secondaryLanguage: String? = null,
    val questionsPath: String = "",
    val questionsEsPath: String? = null,
    val commentsPath: String? = null,
    val isCustom: Boolean = false,
    val hasImportedCommentsOverride: Boolean = false,
    val hasLocalQuestionsOverride: Boolean = false,
    val hasLocalQuestionsEsOverride: Boolean = false,
) {
    val hasSecondaryLanguage: Boolean
        get() = !questionsEsPath.isNullOrBlank() ||
            !secondaryLanguage.isNullOrBlank() ||
            hasLocalQuestionsEsOverride
}

@JsonClass(generateAdapter = true)
data class RawChoice(
    val key: String = "",
    val text: String = "",
)

@JsonClass(generateAdapter = true)
data class RawQuestionEn(
    val id: String = "",
    val number: Int = 0,
    val topic: String = "1",
    val sourceUrl: String = "",
    val text: String = "",
    val choices: List<RawChoice> = emptyList(),
    val community: Map<String, Int> = emptyMap(),
    val acceptedAnswers: List<String> = emptyList(),
    val hasTie: Boolean = false,
    val noVotes: Boolean = false,
    val commentsCount: Int = 0,
)

@JsonClass(generateAdapter = true)
data class RawQuestionEs(
    val number: Int = 0,
    val text: String = "",
    val choices: List<RawChoice> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class RawQuestionComment(
    val id: String = "",
    val author: String = "",
    val date: String = "",
    val text: String = "",
    val selected: List<String> = emptyList(),
    val upvotes: String = "",
    val reply: Boolean = false,
)

data class QuestionComment(
    val id: String,
    val author: String,
    val date: String,
    val text: String,
    val selectedAnswers: List<String>,
    val upvotesCount: Int,
    val upvotesLabel: String,
    val isReply: Boolean,
)

data class QuestionChoice(
    val key: String,
    val textEn: String,
    val textEs: String,
) {
    fun textFor(language: DisplayLanguage): String =
        if (language == DisplayLanguage.EN) textEn else textEs
}

data class CommunityVote(
    val answerKey: String,
    val votes: Int,
    val sharePercent: Float,
    val isTopWinner: Boolean,
)

enum class ExclusionReason {
    TIE,
    NO_VOTES,
}

data class ExcludedQuestionInfo(
    val number: Int,
    val reason: ExclusionReason,
    val summaryVotes: String,
)

data class QuestionItem(
    val number: Int,
    val topic: String,
    val sourceUrl: String,
    val textEn: String,
    val textEs: String,
    val choices: List<QuestionChoice>,
    val communityVotes: List<CommunityVote>,
    val totalCommunityVotes: Int,
    val acceptedAnswers: List<String>,
    val primaryWinnerAnswer: String,
    val commentsCount: Int,
    val requiredSelectionCount: Int,
    val hasExternalDiagramPlaceholder: Boolean,
    val hasMultiPromptSingleVoteNote: Boolean,
) {
    fun textFor(language: DisplayLanguage): String =
        if (language == DisplayLanguage.EN) textEn else textEs

    val isMultiSelect: Boolean
        get() = requiredSelectionCount > 1
}

data class QuestionBankSummary(
    val examId: String = "ace",
    val eligibleQuestions: List<QuestionItem>,
    val questionsByNumber: Map<Int, QuestionItem>,
    val excludedQuestions: List<ExcludedQuestionInfo>,
    val totalRawCount: Int,
    val hasSpanishTranslation: Boolean = true,
) {
    val tiedCount: Int
        get() = excludedQuestions.count { it.reason == ExclusionReason.TIE }

    val noVotesCount: Int
        get() = excludedQuestions.count { it.reason == ExclusionReason.NO_VOTES }
}

enum class TestMode(val labelEs: String, val descriptionEs: String) {
    PRACTICE(
        labelEs = "Modo Práctica",
        descriptionEs = "Ves al instante si acertaste, los votos de la comunidad y puedes marcar como fallida o correcta.",
    ),
    EXAM(
        labelEs = "Modo Examen",
        descriptionEs = "Responde todo el test sin pistas; al finalizar revisas aciertos, comunidad y marcas manuales.",
    ),
}

enum class PoolType(val labelEs: String) {
    ALL("Todo el banco"),
    FAILED_ONLY("Solo falladas"),
    UNANSWERED_ONLY("Solo no contestadas"),
}

enum class SelectionType(val labelEs: String) {
    RANDOM("Selección aleatoria"),
    ALL_QUESTIONS("Todas las preguntas"),
}

enum class DisplayLanguage(val code: String, val labelEs: String) {
    EN("EN", "Inglés"),
    ES("ES", "Castellano"),
}

enum class QuestionOutcomeStatus {
    UNSEEN,
    CORRECT,
    FAILED,
}

enum class ManualOverride {
    NONE,
    FORCED_FAILED,
    FORCED_CORRECT,
}

enum class AffectedTranslationPart(val labelEs: String) {
    QUESTION("Enunciado"),
    OPTIONS("Opciones"),
    BOTH("Enunciado y opciones"),
}

enum class TranslationReportStatus(val labelEs: String) {
    OPEN("Pendiente"),
    REVIEWED("Revisado"),
}
