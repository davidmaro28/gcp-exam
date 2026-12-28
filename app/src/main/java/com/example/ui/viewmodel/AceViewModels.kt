package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AceRepository
import com.example.data.DecodedTestSession
import com.example.data.SyncStatusState
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TranslationReportEntity
import com.example.model.AffectedTranslationPart
import com.example.model.DisplayLanguage
import com.example.model.ExamCatalogEntry
import com.example.model.ManualOverride
import com.example.model.PoolType
import com.example.model.QuestionBankSummary
import com.example.model.QuestionComment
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

data class ExamHubCardItem(
    val entry: ExamCatalogEntry,
    val isDefaultSelected: Boolean,
    val attemptedCount: Int,
    val masteredCount: Int,
    val failedCount: Int,
    val hasActiveSession: Boolean,
    val activeSessionLabel: String?,
)

data class ExamsHubUiState(
    val hasInitialized: Boolean = false,
    val selectedExamId: String? = null,
    val exams: List<ExamHubCardItem> = emptyList(),
    val syncStatus: SyncStatusState = SyncStatusState.Idle,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class ExamsHubViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)

    private val hubCatalogFlow = combine(
        repository.hasInitialized,
        repository.selectedExamId,
        repository.availableExams,
        repository.allProgressByExam,
        repository.allActiveSessionsByExam,
    ) { hasInit, selectedId, exams, progressMap, activeSessions ->
        exams.map { entry ->
            val progressList = progressMap[entry.id].orEmpty()
            val mastered = progressList.count {
                QuestionEvaluation.effectiveStatus(it) == QuestionOutcomeStatus.CORRECT
            }
            val failed = progressList.count {
                QuestionEvaluation.isInFailedPool(it)
            }
            val attempted = progressList.count {
                !QuestionEvaluation.isUnanswered(it)
            }
            val activeSession = activeSessions[entry.id]
            val activeLabel = activeSession?.let {
                "${it.mode.labelEs} · ${it.currentIndex + 1}/${it.questionNumbers.size}"
            }
            ExamHubCardItem(
                entry = entry,
                isDefaultSelected = entry.id == selectedId,
                attemptedCount = attempted,
                masteredCount = mastered,
                failedCount = failed,
                hasActiveSession = activeSession != null,
                activeSessionLabel = activeLabel,
            )
        }.let { items -> Triple(hasInit, selectedId, items) }
    }

    val uiState: StateFlow<ExamsHubUiState> = combine(
        hubCatalogFlow,
        repository.syncStatus,
        _isBusy,
        _statusMessage,
        _errorMessage,
    ) { catalogTriple, syncStatus, isBusy, statusMsg, errorMsg ->
        ExamsHubUiState(
            hasInitialized = catalogTriple.first,
            selectedExamId = catalogTriple.second,
            exams = catalogTriple.third,
            syncStatus = syncStatus,
            isBusy = isBusy,
            statusMessage = statusMsg,
            errorMessage = errorMsg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ExamsHubUiState(),
    )

    fun selectExam(examId: String, onSelected: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val res = repository.selectExam(examId)
            _isBusy.value = false
            res.onSuccess {
                onSelected()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "No se pudo abrir el examen."
            }
        }
    }

    fun importCommentsForExam(examId: String, uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            val res = repository.importCommentsForExam(examId, uri)
            _isBusy.value = false
            res.onSuccess { count ->
                _statusMessage.value = "Comentarios importados: $count preguntas con hilos en '$examId'."
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "El archivo no tiene un formato de comentarios válido."
            }
        }
    }

    fun importCustomExam(
        title: String,
        shortCode: String,
        provider: String,
        description: String,
        questionsUri: Uri,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        onImported: () -> Unit,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            val res = repository.importCustomExam(
                title = title,
                shortCode = shortCode,
                provider = provider,
                description = description,
                questionsUri = questionsUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )
            _isBusy.value = false
            res.onSuccess { entry ->
                _statusMessage.value = "Examen '${entry.title}' importado y seleccionado."
                onImported()
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "No se pudo importar el examen JSON."
            }
        }
    }

    fun deleteCustomExam(examId: String) {
        viewModelScope.launch {
            repository.deleteCustomExam(examId)
            _statusMessage.value = "Examen personalizado eliminado."
        }
    }

    fun clearMessages() {
        _statusMessage.value = null
        _errorMessage.value = null
    }
}

data class HomeUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val activeExam: ExamCatalogEntry? = null,
    val bankSummary: QuestionBankSummary? = null,
    val activeSession: DecodedTestSession? = null,
    val failedPoolCount: Int = 0,
    val masteredCount: Int = 0,
    val attemptedCount: Int = 0,
    val unansweredCount: Int = 0,
    val openTranslationReportsCount: Int = 0,
    val loadedCommentsQuestionCount: Int = 0,
    val hasImportedCommentsOverride: Boolean = false,
    val commentsStatusMessage: String? = null,
    val syncStatus: SyncStatusState = SyncStatusState.Idle,
)

class HomeViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    private val _configError = MutableStateFlow<String?>(null)
    val configError: StateFlow<String?> = _configError.asStateFlow()

    private val _commentsStatusMessage = MutableStateFlow<String?>(null)

    private val bankDetailsFlow = combine(
        repository.activeExam,
        repository.questionBank,
        repository.bankLoadError,
        repository.commentsByQuestion,
        repository.hasImportedCommentsOverride,
    ) { activeExam, bank, loadErr, commentsMap, hasOverride ->
        HomeBankSnapshot(
            activeExam = activeExam,
            bank = bank,
            loadError = loadErr,
            commentsQuestionCount = commentsMap.size,
            hasImportedCommentsOverride = hasOverride,
        )
    }

    private val userProgressFlow = combine(
        repository.progressByQuestion,
        repository.activeSession,
        repository.translationReports,
        repository.syncStatus,
        _commentsStatusMessage,
    ) { progress, activeSession, reports, syncStatus, commentsStatus ->
        HomeProgressSnapshot(
            progress = progress,
            activeSession = activeSession,
            reports = reports,
            syncStatus = syncStatus,
            commentsStatusMessage = commentsStatus,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        bankDetailsFlow,
        userProgressFlow,
    ) { bankSnap, progSnap ->
        val bank = bankSnap.bank
        val progress = progSnap.progress
        val eligible = bank?.eligibleQuestions.orEmpty()
        val failedCount = eligible.count { QuestionEvaluation.isInFailedPool(progress[it.number]) }
        val masteredCount = eligible.count {
            QuestionEvaluation.effectiveStatus(progress[it.number]) == QuestionOutcomeStatus.CORRECT
        }
        val unansweredCount = eligible.count { QuestionEvaluation.isUnanswered(progress[it.number]) }
        val attemptedCount = eligible.size - unansweredCount
        val openReports = progSnap.reports.count { it.status != "REVIEWED" }

        HomeUiState(
            isLoading = bank == null && bankSnap.loadError == null,
            loadError = bankSnap.loadError,
            activeExam = bankSnap.activeExam,
            bankSummary = bank,
            activeSession = progSnap.activeSession,
            failedPoolCount = failedCount,
            masteredCount = masteredCount,
            attemptedCount = attemptedCount,
            unansweredCount = unansweredCount,
            openTranslationReportsCount = openReports,
            loadedCommentsQuestionCount = bankSnap.commentsQuestionCount,
            hasImportedCommentsOverride = bankSnap.hasImportedCommentsOverride,
            commentsStatusMessage = progSnap.commentsStatusMessage,
            syncStatus = progSnap.syncStatus,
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

    fun importCommentsForActiveExam(uri: Uri) {
        val examId = repository.selectedExamId.value ?: AceRepository.DEFAULT_EXAM_ID
        viewModelScope.launch {
            _commentsStatusMessage.value = null
            val result = repository.importCommentsForExam(examId, uri)
            result.onSuccess { count ->
                _commentsStatusMessage.value = "Archivo comments.txt cargado ($count preguntas con comentarios)."
            }.onFailure { err ->
                _commentsStatusMessage.value =
                    "Error al leer comments.txt: ${err.localizedMessage ?: "formato inválido"}"
            }
        }
    }

    fun clearCommentsStatus() {
        _commentsStatusMessage.value = null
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

private data class HomeBankSnapshot(
    val activeExam: ExamCatalogEntry?,
    val bank: QuestionBankSummary?,
    val loadError: String?,
    val commentsQuestionCount: Int,
    val hasImportedCommentsOverride: Boolean,
)

private data class HomeProgressSnapshot(
    val progress: Map<Int, QuestionProgressEntity>,
    val activeSession: DecodedTestSession?,
    val reports: List<TranslationReportEntity>,
    val syncStatus: SyncStatusState,
    val commentsStatusMessage: String?,
)

sealed interface TestSessionUiState {
    data object Loading : TestSessionUiState
    data class NotFound(val message: String) : TestSessionUiState
    data class Ready(
        val session: DecodedTestSession,
        val questions: List<QuestionItem>,
        val currentQuestion: QuestionItem,
        val progressByQuestion: Map<Int, QuestionProgressEntity>,
        val commentsByQuestion: Map<Int, List<QuestionComment>>,
        val hasSpanishTranslation: Boolean,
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
        repository.commentsByQuestion,
    ) { session, bank, progress, comments ->
        if (bank == null) {
            return@combine TestSessionUiState.Loading
        }
        if (session == null) {
            return@combine TestSessionUiState.NotFound("No se encontró la sesión solicitada.")
        }
        if (bank.examId != session.examId) {
            return@combine TestSessionUiState.Loading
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
            commentsByQuestion = comments,
            hasSpanishTranslation = bank.hasSpanishTranslation,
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
        val ready = uiState.value as? TestSessionUiState.Ready
        viewModelScope.launch {
            repository.applyManualOverride(
                questionNumber = questionNumber,
                override = ManualOverride.FORCED_FAILED,
                examIdOverride = ready?.session?.examId,
            )
            _toastMessage.value = "Pregunta #$questionNumber añadida a tu lista de falladas."
        }
    }

    fun markQuestionAsCorrect(questionNumber: Int) {
        val ready = uiState.value as? TestSessionUiState.Ready
        viewModelScope.launch {
            repository.applyManualOverride(
                questionNumber = questionNumber,
                override = ManualOverride.FORCED_CORRECT,
                examIdOverride = ready?.session?.examId,
            )
            _toastMessage.value = "Pregunta #$questionNumber marcada como correcta."
        }
    }

    fun createTranslationReport(
        question: QuestionItem,
        affectedPart: AffectedTranslationPart,
        note: String,
    ) {
        val ready = uiState.value as? TestSessionUiState.Ready
        viewModelScope.launch {
            repository.createTranslationReport(
                question = question,
                affectedPart = affectedPart,
                userNote = note,
                examIdOverride = ready?.session?.examId,
            )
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
