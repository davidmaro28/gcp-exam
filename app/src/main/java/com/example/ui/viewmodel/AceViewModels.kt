package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AceRepository
import com.example.data.DecodedTestSession
import com.example.data.SyncStatusState
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TranslationReportEntity
import com.example.data.remote.GitHubExamContributor
import com.example.data.remote.GitHubPrResult
import java.io.File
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

sealed interface PrSubmissionState {
    data object Idle : PrSubmissionState
    data object Submitting : PrSubmissionState
    data class Success(val result: GitHubPrResult) : PrSubmissionState
    data class Error(val message: String) : PrSubmissionState
}

data class ExamsHubUiState(
    val hasInitialized: Boolean = false,
    val activeProfileId: String = AceRepository.GUEST_PROFILE_ID,
    val selectedExamId: String? = null,
    val exams: List<ExamHubCardItem> = emptyList(),
    val syncStatus: SyncStatusState = SyncStatusState.Idle,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val prSubmissionState: PrSubmissionState = PrSubmissionState.Idle,
)

class ExamsHubViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _prSubmissionState = MutableStateFlow<PrSubmissionState>(PrSubmissionState.Idle)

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

    private val hubFeedbackFlow = combine(
        _isBusy,
        _statusMessage,
        _errorMessage,
        _prSubmissionState,
    ) { isBusy, statusMsg, errorMsg, prState ->
        HubFeedbackSnapshot(
            isBusy = isBusy,
            statusMessage = statusMsg,
            errorMessage = errorMsg,
            prSubmissionState = prState,
        )
    }

    val uiState: StateFlow<ExamsHubUiState> = combine(
        hubCatalogFlow,
        repository.activeProfileId,
        repository.syncStatus,
        hubFeedbackFlow,
    ) { catalogTriple, profileId, syncStatus, feedback ->
        ExamsHubUiState(
            hasInitialized = catalogTriple.first,
            activeProfileId = profileId,
            selectedExamId = catalogTriple.second,
            exams = catalogTriple.third,
            syncStatus = syncStatus,
            isBusy = feedback.isBusy,
            statusMessage = feedback.statusMessage,
            errorMessage = feedback.errorMessage,
            prSubmissionState = feedback.prSubmissionState,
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

    fun importCommentsForExam(
        examId: String,
        uri: Uri,
        sendPr: Boolean = false,
        branchName: String = "",
        githubToken: String = "",
        onLocalOnlyDone: () -> Unit = {},
    ) {
        importExamUpdates(
            examId = examId,
            questionsEnUri = null,
            questionsEsUri = null,
            commentsUri = uri,
            sendPr = sendPr,
            branchName = branchName,
            githubToken = githubToken,
            onLocalOnlyDone = onLocalOnlyDone,
        )
    }

    fun importExamUpdates(
        examId: String,
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean = false,
        branchName: String = "",
        githubToken: String = "",
        onLocalOnlyDone: () -> Unit = {},
    ) {
        val includeEn = questionsEnUri != null
        val includeEs = questionsEsUri != null
        val includeComments = commentsUri != null
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            if (sendPr) {
                _prSubmissionState.value = PrSubmissionState.Submitting
            }
            val res = repository.importExamUpdates(
                examId = examId,
                questionsEnUri = questionsEnUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )
            if (res.isFailure) {
                _isBusy.value = false
                val msg = res.exceptionOrNull()?.localizedMessage
                    ?: "Alguno de los archivos JSON seleccionados no tiene un formato válido."
                if (sendPr) {
                    _prSubmissionState.value = PrSubmissionState.Error(msg)
                } else {
                    _errorMessage.value = msg
                }
                return@launch
            }
            val (_, _, commentsCount) = res.getOrThrow()
            val updatedParts = listOfNotNull(
                if (includeEn) "EN" else null,
                if (includeEs) "ES" else null,
                if (includeComments) "comentarios ($commentsCount preg.)" else null,
            ).joinToString(" + ")

            if (!sendPr) {
                _isBusy.value = false
                _statusMessage.value =
                    "Actualización ($updatedParts) guardada solo en local. Solo se verá en este dispositivo."
                onLocalOnlyDone()
                return@launch
            }

            val prRes = repository.submitExamPullRequest(
                examId = examId,
                branchName = branchName,
                githubToken = githubToken,
                isCommentsOnly = !includeEn && !includeEs && includeComments,
                isNewExam = false,
                includeQuestionsEn = includeEn,
                includeQuestionsEs = includeEs,
                includeComments = includeComments,
            )
            _isBusy.value = false
            prRes.onSuccess { prResult ->
                _prSubmissionState.value = PrSubmissionState.Success(prResult)
                _statusMessage.value =
                    "PR #${prResult.pullRequestNumber} creada en rama '${prResult.branchName}'."
            }.onFailure { err ->
                _prSubmissionState.value = PrSubmissionState.Error(
                    "Actualización ($updatedParts) guardada en local, pero falló la PR: " +
                        (err.localizedMessage ?: "revisa tu token de GitHub.")
                )
            }
        }
    }

    fun clearLocalCommentsForExam(examId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            val res = repository.clearLocalCommentsOverride(examId)
            _isBusy.value = false
            res.onSuccess {
                _statusMessage.value = "Cambios locales eliminados para '$examId'."
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "No se pudieron restablecer los archivos locales."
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
        sendPr: Boolean = false,
        branchName: String = "",
        githubToken: String = "",
        onLocalOnlyDone: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            _statusMessage.value = null
            if (sendPr) {
                _prSubmissionState.value = PrSubmissionState.Submitting
            }
            val res = repository.importCustomExam(
                title = title,
                shortCode = shortCode,
                provider = provider,
                description = description,
                questionsUri = questionsUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )
            if (res.isFailure) {
                _isBusy.value = false
                val msg = res.exceptionOrNull()?.localizedMessage ?: "No se pudo importar el examen JSON."
                if (sendPr) {
                    _prSubmissionState.value = PrSubmissionState.Error(msg)
                } else {
                    _errorMessage.value = msg
                }
                return@launch
            }

            val entry = res.getOrThrow()
            if (!sendPr) {
                _isBusy.value = false
                _statusMessage.value =
                    "Examen '${entry.title}' importado solo en local (visible únicamente en este dispositivo)."
                onLocalOnlyDone()
                return@launch
            }

            val prRes = repository.submitExamPullRequest(
                examId = entry.id,
                branchName = branchName.ifBlank {
                    GitHubExamContributor.buildBranchName(entry.title.ifBlank { entry.id }, isCommentsOnly = false)
                },
                githubToken = githubToken,
                entryOverride = entry,
                isCommentsOnly = false,
                isNewExam = true,
                includeQuestionsEn = true,
                includeQuestionsEs = questionsEsUri != null,
                includeComments = commentsUri != null,
            )
            _isBusy.value = false
            prRes.onSuccess { prResult ->
                _prSubmissionState.value = PrSubmissionState.Success(prResult)
                _statusMessage.value =
                    "PR #${prResult.pullRequestNumber} creada en rama '${prResult.branchName}'."
            }.onFailure { err ->
                _prSubmissionState.value = PrSubmissionState.Error(
                    "El examen se guardó en local, pero falló el envío de la PR: " +
                        (err.localizedMessage ?: "revisa tu token de GitHub.")
                )
            }
        }
    }

    fun deleteCustomExam(examId: String) {
        viewModelScope.launch {
            repository.deleteCustomExam(examId)
            _statusMessage.value = "Examen personalizado eliminado."
        }
    }

    fun submitExamPullRequest(
        examId: String,
        branchName: String,
        token: String,
    ) {
        viewModelScope.launch {
            _prSubmissionState.value = PrSubmissionState.Submitting
            val targetEntry = uiState.value.exams.firstOrNull { it.entry.id == examId }?.entry
            val isNewExam = targetEntry?.isCustom == true
            val (includeEn, includeEs, includeComments) = resolveShareFlags(targetEntry)
            val res = repository.submitExamPullRequest(
                examId = examId,
                branchName = branchName,
                githubToken = token,
                isCommentsOnly = !isNewExam && !includeEn && !includeEs && includeComments,
                isNewExam = isNewExam,
                includeQuestionsEn = includeEn,
                includeQuestionsEs = includeEs,
                includeComments = includeComments,
            )
            res.onSuccess { prResult ->
                _prSubmissionState.value = PrSubmissionState.Success(prResult)
                _statusMessage.value =
                    "PR #${prResult.pullRequestNumber} creada en rama '${prResult.branchName}'."
            }.onFailure { err ->
                _prSubmissionState.value = PrSubmissionState.Error(
                    err.localizedMessage ?: "No se pudo crear la rama o la Pull Request."
                )
            }
        }
    }

    fun exportExamPrZip(
        examId: String,
        branchName: String,
        onReady: (File) -> Unit,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val targetEntry = uiState.value.exams.firstOrNull { it.entry.id == examId }?.entry
            val (includeEn, includeEs, includeComments) = resolveShareFlags(targetEntry)
            val res = repository.exportExamPrZip(
                examId = examId,
                branchName = branchName,
                includeQuestionsEn = includeEn,
                includeQuestionsEs = includeEs,
                includeComments = includeComments,
            )
            _isBusy.value = false
            res.onSuccess { file ->
                onReady(file)
            }.onFailure { err ->
                _errorMessage.value =
                    err.localizedMessage ?: "No se pudo generar el ZIP para la Pull Request."
            }
        }
    }

    private fun resolveShareFlags(entry: ExamCatalogEntry?): Triple<Boolean, Boolean, Boolean> {
        if (entry == null) return Triple(false, false, true)
        if (entry.isCustom) {
            return Triple(
                true,
                entry.hasSecondaryLanguage,
                !entry.commentsPath.isNullOrBlank() || entry.hasImportedCommentsOverride,
            )
        }
        val anyOverride = entry.hasLocalQuestionsOverride ||
            entry.hasLocalQuestionsEsOverride ||
            entry.hasImportedCommentsOverride
        return if (anyOverride) {
            Triple(
                entry.hasLocalQuestionsOverride,
                entry.hasLocalQuestionsEsOverride,
                entry.hasImportedCommentsOverride,
            )
        } else {
            Triple(false, false, true)
        }
    }

    fun resetPrSubmissionState() {
        _prSubmissionState.value = PrSubmissionState.Idle
    }

    fun clearMessages() {
        _statusMessage.value = null
        _errorMessage.value = null
    }
}

private data class HubFeedbackSnapshot(
    val isBusy: Boolean,
    val statusMessage: String?,
    val errorMessage: String?,
    val prSubmissionState: PrSubmissionState,
)

data class HomeUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val activeExam: ExamCatalogEntry? = null,
    val bankSummary: QuestionBankSummary? = null,
    val activeSession: DecodedTestSession? = null,
    val failedPoolCount: Int = 0,
    val failedQuestionNumbers: Set<Int> = emptySet(),
    val masteredCount: Int = 0,
    val attemptedCount: Int = 0,
    val unansweredCount: Int = 0,
    val unansweredQuestionNumbers: Set<Int> = emptySet(),
    val openTranslationReportsCount: Int = 0,
    val loadedCommentsQuestionCount: Int = 0,
    val hasImportedCommentsOverride: Boolean = false,
    val hasLocalQuestionOverrides: Boolean = false,
    val commentsStatusMessage: String? = null,
    val syncStatus: SyncStatusState = SyncStatusState.Idle,
    val prSubmissionState: PrSubmissionState = PrSubmissionState.Idle,
)

class HomeViewModel(
    private val repository: AceRepository,
) : ViewModel() {

    private val _configError = MutableStateFlow<String?>(null)
    val configError: StateFlow<String?> = _configError.asStateFlow()

    private val _commentsStatusMessage = MutableStateFlow<String?>(null)
    private val _prSubmissionState = MutableStateFlow<PrSubmissionState>(PrSubmissionState.Idle)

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
        combine(_commentsStatusMessage, _prSubmissionState) { msg, pr -> msg to pr },
    ) { progress, activeSession, reports, syncStatus, statusPair ->
        HomeProgressSnapshot(
            progress = progress,
            activeSession = activeSession,
            reports = reports,
            syncStatus = syncStatus,
            commentsStatusMessage = statusPair.first,
            prSubmissionState = statusPair.second,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        bankDetailsFlow,
        userProgressFlow,
    ) { bankSnap, progSnap ->
        val bank = bankSnap.bank
        val progress = progSnap.progress
        val eligible = bank?.eligibleQuestions.orEmpty()
        val failedNumbers = eligible
            .filter { QuestionEvaluation.isInFailedPool(progress[it.number]) }
            .map { it.number }
            .toSet()
        val masteredCount = eligible.count {
            QuestionEvaluation.effectiveStatus(progress[it.number]) == QuestionOutcomeStatus.CORRECT
        }
        val unansweredNumbers = eligible
            .filter { QuestionEvaluation.isUnanswered(progress[it.number]) }
            .map { it.number }
            .toSet()
        val attemptedCount = eligible.size - unansweredNumbers.size
        val openReports = progSnap.reports.count { it.status != "REVIEWED" }

        HomeUiState(
            isLoading = bank == null && bankSnap.loadError == null,
            loadError = bankSnap.loadError,
            activeExam = bankSnap.activeExam,
            bankSummary = bank,
            activeSession = progSnap.activeSession,
            failedPoolCount = failedNumbers.size,
            failedQuestionNumbers = failedNumbers,
            masteredCount = masteredCount,
            attemptedCount = attemptedCount,
            unansweredCount = unansweredNumbers.size,
            unansweredQuestionNumbers = unansweredNumbers,
            openTranslationReportsCount = openReports,
            loadedCommentsQuestionCount = bankSnap.commentsQuestionCount,
            hasImportedCommentsOverride = bankSnap.hasImportedCommentsOverride,
            hasLocalQuestionOverrides = bankSnap.activeExam?.let {
                !it.isCustom && (it.hasLocalQuestionsOverride || it.hasLocalQuestionsEsOverride)
            } == true,
            commentsStatusMessage = progSnap.commentsStatusMessage,
            syncStatus = progSnap.syncStatus,
            prSubmissionState = progSnap.prSubmissionState,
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
        recentFirst: Boolean = false,
        randomizeSelection: Boolean = true,
        selectedTopics: Set<String> = emptySet(),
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
                recentFirst = recentFirst,
                randomizeSelection = randomizeSelection,
                selectedTopics = selectedTopics,
            )
            result.onSuccess { sessionId ->
                onCreated(sessionId)
            }.onFailure { err ->
                _configError.value = err.localizedMessage ?: "No se pudo iniciar el test."
            }
        }
    }

    fun importCommentsForActiveExam(
        uri: Uri,
        sendPr: Boolean = false,
        branchName: String = "",
        githubToken: String = "",
        onLocalOnlyDone: () -> Unit = {},
    ) {
        importExamUpdatesForActiveExam(
            questionsEnUri = null,
            questionsEsUri = null,
            commentsUri = uri,
            sendPr = sendPr,
            branchName = branchName,
            githubToken = githubToken,
            onLocalOnlyDone = onLocalOnlyDone,
        )
    }

    fun importExamUpdatesForActiveExam(
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
        sendPr: Boolean = false,
        branchName: String = "",
        githubToken: String = "",
        onLocalOnlyDone: () -> Unit = {},
    ) {
        val examId = repository.selectedExamId.value ?: AceRepository.DEFAULT_EXAM_ID
        val includeEn = questionsEnUri != null
        val includeEs = questionsEsUri != null
        val includeComments = commentsUri != null
        viewModelScope.launch {
            _commentsStatusMessage.value = null
            if (sendPr) {
                _prSubmissionState.value = PrSubmissionState.Submitting
            }
            val result = repository.importExamUpdates(
                examId = examId,
                questionsEnUri = questionsEnUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )
            if (result.isFailure) {
                val msg = result.exceptionOrNull()?.localizedMessage ?: "Alguno de los archivos JSON es inválido."
                if (sendPr) {
                    _prSubmissionState.value = PrSubmissionState.Error(msg)
                } else {
                    _commentsStatusMessage.value = msg
                }
                return@launch
            }
            val (_, _, commentsCount) = result.getOrThrow()
            val updatedParts = listOfNotNull(
                if (includeEn) "EN" else null,
                if (includeEs) "ES" else null,
                if (includeComments) "comentarios ($commentsCount preg.)" else null,
            ).joinToString(" + ")

            if (!sendPr) {
                _commentsStatusMessage.value =
                    "Actualización ($updatedParts) guardada solo en local. Solo se verá en este dispositivo."
                onLocalOnlyDone()
                return@launch
            }

            val prRes = repository.submitExamPullRequest(
                examId = examId,
                branchName = branchName,
                githubToken = githubToken,
                isCommentsOnly = !includeEn && !includeEs && includeComments,
                isNewExam = false,
                includeQuestionsEn = includeEn,
                includeQuestionsEs = includeEs,
                includeComments = includeComments,
            )
            prRes.onSuccess { prResult ->
                _prSubmissionState.value = PrSubmissionState.Success(prResult)
                _commentsStatusMessage.value =
                    "PR #${prResult.pullRequestNumber} creada en rama '${prResult.branchName}'."
            }.onFailure { err ->
                _prSubmissionState.value = PrSubmissionState.Error(
                    "Actualización ($updatedParts) guardada en local, pero falló la PR: " +
                        (err.localizedMessage ?: "revisa tu token de GitHub.")
                )
            }
        }
    }

    fun resetPrSubmissionState() {
        _prSubmissionState.value = PrSubmissionState.Idle
    }

    fun clearLocalCommentsForActiveExam() {
        val examId = repository.selectedExamId.value ?: AceRepository.DEFAULT_EXAM_ID
        viewModelScope.launch {
            _commentsStatusMessage.value = null
            repository.clearLocalCommentsOverride(examId)
            _commentsStatusMessage.value = "Cambios locales eliminados. Se usan los archivos incluidos."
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

    fun onAuthUserChanged(uid: String?) {
        viewModelScope.launch {
            repository.onAuthUserChanged(uid)
            if (!uid.isNullOrBlank()) {
                repository.syncWithCloud()
            }
        }
    }

    fun onSignedOut() {
        viewModelScope.launch {
            repository.resetSyncStateOnSignOut()
        }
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
    val prSubmissionState: PrSubmissionState,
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
        val deferredCount: Int = 0,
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
        val deferredCount = questions.count { q ->
            val isRevealedPractice = session.mode == TestMode.PRACTICE && q.number in session.revealedNumbers
            !isRevealedPractice && q.number in session.deferredNumbers
        }
        TestSessionUiState.Ready(
            session = session.copy(currentIndex = safeIdx),
            questions = questions,
            currentQuestion = currentQuestion,
            progressByQuestion = progress,
            commentsByQuestion = comments,
            hasSpanishTranslation = bank.hasSpanishTranslation,
            answeredCount = answeredCount,
            deferredCount = deferredCount,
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
        if (ready.session.currentIndex >= ready.questions.lastIndex) return
        val current = ready.currentQuestion
        val nextIndex = ready.session.currentIndex + 1
        val shouldDefer = when (ready.session.mode) {
            TestMode.PRACTICE -> current.number !in ready.session.revealedNumbers
            TestMode.EXAM -> {
                val selectedSet = QuestionEvaluation.selectionToSet(
                    ready.session.answersByQuestion[current.number]
                )
                selectedSet.size < current.requiredSelectionCount
            }
        }
        if (shouldDefer) {
            viewModelScope.launch {
                repository.deferSessionQuestion(
                    sessionId = sessionId,
                    questionNumber = current.number,
                    advanceToIndex = nextIndex,
                )
            }
        } else {
            goToIndex(nextIndex)
        }
    }

    fun deferCurrentQuestion() {
        val ready = uiState.value as? TestSessionUiState.Ready ?: return
        if (ready.session.completed) return
        val current = ready.currentQuestion
        if (ready.session.mode == TestMode.PRACTICE && current.number in ready.session.revealedNumbers) {
            return
        }
        val nextIndex = if (ready.session.currentIndex < ready.questions.lastIndex) {
            ready.session.currentIndex + 1
        } else {
            null
        }
        viewModelScope.launch {
            repository.deferSessionQuestion(
                sessionId = sessionId,
                questionNumber = current.number,
                advanceToIndex = nextIndex,
            )
            if (nextIndex == null) {
                _toastMessage.value = "Pregunta #${current.number} marcada para responder más tarde."
            }
        }
    }

    fun unmarkDeferredQuestion(questionNumber: Int) {
        val ready = uiState.value as? TestSessionUiState.Ready ?: return
        if (ready.session.completed) return
        viewModelScope.launch {
            repository.unmarkDeferredQuestion(
                sessionId = sessionId,
                questionNumber = questionNumber,
            )
            _toastMessage.value = "Pregunta #$questionNumber quitada de responder más tarde."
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
