package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AceRepository
import com.example.data.DecodedTestSession
import com.example.data.SyncStatusState
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TranslationReportEntity
import com.example.model.AffectedTranslationPart
import com.example.model.DisplayLanguage
import com.example.model.ManualOverride
import com.example.model.PoolType
import com.example.model.QuestionBankSummary
import com.example.model.QuestionEvaluation
import com.example.model.QuestionItem
import com.example.model.QuestionOutcomeStatus
import com.example.model.SelectionType
import com.example.model.TestMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val bankSummary: QuestionBankSummary? = null,
    val activeSession: DecodedTestSession? = null,
    val failedPoolCount: Int = 0,
    val masteredCount: Int = 0,
    val attemptedCount: Int = 0,
    val unansweredCount: Int = 0,
    val openTranslationReportsCount: Int = 0,
    val syncStatus: SyncStatusState = SyncStatusState.Idle,
)

class HomeViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    private val _configError = MutableStateFlow<String?>(null)
    val configError: StateFlow<String?> = _configError.asStateFlow()

    val uiState: StateFlow<HomeUiState> = combine(
        repository.questionBank,
        repository.bankLoadError,
        repository.progressByQuestion,
        repository.activeSession,
        repository.translationReports,
        repository.syncStatus,
    ) { values ->
        val bank = values[0] as QuestionBankSummary?
        val loadErr = values[1] as String?
        @Suppress("UNCHECKED_CAST")
        val progress = values[2] as Map<Int, QuestionProgressEntity>
        val activeSession = values[3] as DecodedTestSession?
        @Suppress("UNCHECKED_CAST")
        val reports = values[4] as List<TranslationReportEntity>
        val syncStatus = values[5] as SyncStatusState

        val eligible = bank?.eligibleQuestions.orEmpty()
        val failedCount = eligible.count { QuestionEvaluation.isInFailedPool(progress[it.number]) }
        val masteredCount = eligible.count {
            QuestionEvaluation.effectiveStatus(progress[it.number]) == QuestionOutcomeStatus.CORRECT
        }
        val unansweredCount = eligible.count { QuestionEvaluation.isUnanswered(progress[it.number]) }
        val attemptedCount = eligible.size - unansweredCount
        val openReports = reports.count { it.status != "REVIEWED" }

        HomeUiState(
            isLoading = bank == null && loadErr == null,
            loadError = loadErr,
            bankSummary = bank,
            activeSession = activeSession,
            failedPoolCount = failedCount,
            masteredCount = masteredCount,
            attemptedCount = attemptedCount,
            unansweredCount = unansweredCount,
            openTranslationReportsCount = openReports,
            syncStatus = syncStatus,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = HomeUiState(),
    )

    fun startNewTest(
        mode: TestMode,
        poolType: PoolType,
        selectionType: SelectionType,
        randomCount: Int,
        shuffleAllQuestions: Boolean,
        onCreated: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _configError.value = null
            val result = repository.createTestSession(
                mode = mode,
                poolType = poolType,
                selectionType = selectionType,
                randomCount = randomCount,
                shuffleAllQuestions = shuffleAllQuestions,
            )
            result.onSuccess { sessionId ->
                onCreated(sessionId)
            }.onFailure { err ->
                _configError.value = err.localizedMessage ?: "No se pudo iniciar el test."
            }
        }
    }

    fun clearConfigError() {
        _configError.value = null
    }

    fun syncWithCloud() {
        viewModelScope.launch {
            repository.syncWithCloud()
        }
    }

    fun onSignedOut() {
        repository.resetSyncStateOnSignOut()
    }
}

sealed interface TestSessionUiState {
    data object Loading : TestSessionUiState
    data class NotFound(val message: String) : TestSessionUiState
    data class Ready(
        val session: DecodedTestSession,
        val questions: List<QuestionItem>,
        val currentQuestion: QuestionItem,
        val progressByQuestion: Map<Int, QuestionProgressEntity>,
        val answeredCount: Int,
    ) : TestSessionUiState
}

class TestSessionViewModel(
    private val repository: AceRepository,
    private val sessionId: String,
) : ViewModel() {

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    val uiState: StateFlow<TestSessionUiState> = combine(
        repository.observeSession(sessionId),
        repository.questionBank,
        repository.progressByQuestion,
    ) { session, bank, progress ->
        if (bank == null) {
            return@combine TestSessionUiState.Loading
        }
        if (session == null) {
            return@combine TestSessionUiState.NotFound("No se encontró la sesión solicitada.")
        }
        val questions = session.questionNumbers.mapNotNull { bank.questionsByNumber[it] }
        if (questions.isEmpty()) {
            return@combine TestSessionUiState.NotFound("Las preguntas de esta sesión no están disponibles.")
        }
        val safeIdx = session.currentIndex.coerceIn(0, questions.lastIndex)
        val currentQuestion = questions[safeIdx]
        val answeredCount = questions.count { !session.answersByQuestion[it.number].isNullOrBlank() }
        TestSessionUiState.Ready(
            session = session.copy(currentIndex = safeIdx),
            questions = questions,
            currentQuestion = currentQuestion,
            progressByQuestion = progress,
            answeredCount = answeredCount,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = TestSessionUiState.Loading,
    )

    fun toggleOption(question: QuestionItem, optionKey: String) {
        val ready = uiState.value as? TestSessionUiState.Ready ?: return
        if (ready.session.completed) return
        if (ready.session.mode == TestMode.PRACTICE && question.number in ready.session.revealedNumbers) {
            return
        }

        val currentSelection = QuestionEvaluation.selectionToSet(
            ready.session.answersByQuestion[question.number]
        ).toMutableSet()

        val cleanKey = optionKey.trim().uppercase()
        if (!question.isMultiSelect) {
            val next = if (currentSelection.contains(cleanKey)) "" else cleanKey
            viewModelScope.launch {
                repository.updateSessionAnswer(sessionId, question.number, next)
            }
        } else {
            if (currentSelection.contains(cleanKey)) {
                currentSelection.remove(cleanKey)
            } else {
                if (currentSelection.size >= question.requiredSelectionCount) {
                    _toastMessage.value =
                        "Esta pregunta requiere ${question.requiredSelectionCount} opciones. Desmarca una primero."
                    return
                }
                currentSelection.add(cleanKey)
            }
            val normalized = QuestionEvaluation.normalizeSelection(currentSelection)
            viewModelScope.launch {
                repository.updateSessionAnswer(sessionId, question.number, normalized)
            }
        }
    }

    fun setDisplayLanguage(language: DisplayLanguage) {
        viewModelScope.launch {
            repository.updateSessionLanguage(sessionId, language)
        }
    }

    fun goToIndex(index: Int) {
        viewModelScope.launch {
            repository.updateSessionIndex(sessionId, index)
        }
    }

    fun goNext() {
        val ready = uiState.value as? TestSessionUiState.Ready ?: return
        if (ready.session.currentIndex < ready.questions.lastIndex) {
            goToIndex(ready.session.currentIndex + 1)
        }
    }

    fun goPrevious() {
        val ready = uiState.value as? TestSessionUiState.Ready ?: return
        if (ready.session.currentIndex > 0) {
            goToIndex(ready.session.currentIndex - 1)
        }
    }

    fun checkPracticeAnswer(questionNumber: Int) {
        viewModelScope.launch {
            repository.revealPracticeAnswer(sessionId, questionNumber)
        }
    }

    fun completeSession(onCompleted: () -> Unit) {
        viewModelScope.launch {
            repository.completeSession(sessionId)
            onCompleted()
        }
    }

    fun markQuestionAsFailed(questionNumber: Int) {
        viewModelScope.launch {
            repository.applyManualOverride(questionNumber, ManualOverride.FORCED_FAILED)
            _toastMessage.value = "Pregunta #$questionNumber añadida a tu lista de falladas."
        }
    }

    fun markQuestionAsCorrect(questionNumber: Int) {
        viewModelScope.launch {
            repository.applyManualOverride(questionNumber, ManualOverride.FORCED_CORRECT)
            _toastMessage.value = "Pregunta #$questionNumber marcada como correcta."
        }
    }

    fun createTranslationReport(
        question: QuestionItem,
        affectedPart: AffectedTranslationPart,
        note: String,
    ) {
        viewModelScope.launch {
            repository.createTranslationReport(question, affectedPart, note)
            _toastMessage.value = "Error de traducción guardado en el registro (#${question.number})."
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }
}

class TranslationRegistryViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    val reports: StateFlow<List<TranslationReportEntity>> =
        repository.translationReports.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList(),
        )

    fun updateReportNote(
        reportId: String,
        affectedPart: AffectedTranslationPart,
        note: String,
    ) {
        viewModelScope.launch {
            repository.updateTranslationReportNote(reportId, affectedPart, note)
        }
    }

    fun markAsReviewed(reportId: String) {
        viewModelScope.launch {
            repository.markTranslationReportReviewed(reportId)
        }
    }

    fun deleteReport(reportId: String) {
        viewModelScope.launch {
            repository.deleteTranslationReport(reportId)
        }
    }

    fun exportJson(onReady: (String) -> Unit) {
        viewModelScope.launch {
            val json = repository.buildTranslationExportJson()
            onReady(json)
        }
    }
}
