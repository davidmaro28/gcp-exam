package com.example.data

import android.content.Context
import com.example.data.local.AceDatabase
import com.example.data.local.AppDao
import com.example.data.local.QuestionBankLoader
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TestSessionEntity
import com.example.data.local.TranslationReportEntity
import com.example.data.remote.CloudSyncRepository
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
import com.example.model.TranslationReportStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

sealed interface SyncStatusState {
    data object Idle : SyncStatusState
    data object Syncing : SyncStatusState
    data class Synced(val timestampMillis: Long, val summary: String) : SyncStatusState
    data class Error(val message: String) : SyncStatusState
}

data class DecodedTestSession(
    val entity: TestSessionEntity,
    val mode: TestMode,
    val poolType: PoolType,
    val selectionType: SelectionType,
    val questionNumbers: List<Int>,
    val currentIndex: Int,
    val answersByQuestion: Map<Int, String>,
    val revealedNumbers: Set<Int>,
    val displayLanguage: DisplayLanguage,
    val completed: Boolean,
)

class AceRepository(
    context: Context,
    private val dao: AppDao = AceDatabase.getInstance(context).appDao(),
    private val loader: QuestionBankLoader = QuestionBankLoader(context),
    private val cloudSync: CloudSyncRepository = CloudSyncRepository(context),
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _questionBank = MutableStateFlow<QuestionBankSummary?>(null)
    val questionBank: StateFlow<QuestionBankSummary?> = _questionBank.asStateFlow()

    private val _bankLoadError = MutableStateFlow<String?>(null)
    val bankLoadError: StateFlow<String?> = _bankLoadError.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatusState>(SyncStatusState.Idle)
    val syncStatus: StateFlow<SyncStatusState> = _syncStatus.asStateFlow()

    val progressByQuestion: StateFlow<Map<Int, QuestionProgressEntity>> =
        dao.observeAllProgress()
            .map { list -> list.associateBy { it.questionNumber } }
            .stateIn(repoScope, SharingStarted.Eagerly, emptyMap())

    val activeSession: Flow<DecodedTestSession?> =
        dao.observeActiveSession().map { entity -> entity?.let(::decodeSession) }

    val translationReports: Flow<List<TranslationReportEntity>> =
        dao.observeAllTranslationReports()

    init {
        repoScope.launch {
            loadBankIfNeeded()
        }
    }

    suspend fun loadBankIfNeeded() {
        if (_questionBank.value != null) return
        try {
            _questionBank.value = loader.loadBank()
            _bankLoadError.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _bankLoadError.value = e.localizedMessage ?: "No se pudo cargar el banco de preguntas."
        }
    }

    fun observeSession(sessionId: String): Flow<DecodedTestSession?> =
        dao.observeSessionById(sessionId).map { entity -> entity?.let(::decodeSession) }

    suspend fun createTestSession(
        mode: TestMode,
        poolType: PoolType,
        selectionType: SelectionType,
        randomCount: Int,
        shuffleAllQuestions: Boolean,
    ): Result<String> {
        val bank = _questionBank.value ?: return Result.failure(
            IllegalStateException("El banco de preguntas aún se está cargando.")
        )
        val progress = progressByQuestion.value
        val candidatePool = when (poolType) {
            PoolType.ALL -> bank.eligibleQuestions
            PoolType.FAILED_ONLY -> bank.eligibleQuestions.filter { q ->
                QuestionEvaluation.isInFailedPool(progress[q.number])
            }
            PoolType.UNANSWERED_ONLY -> bank.eligibleQuestions.filter { q ->
                QuestionEvaluation.isUnanswered(progress[q.number])
            }
        }
        if (candidatePool.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    when (poolType) {
                        PoolType.FAILED_ONLY -> "No hay preguntas falladas en tu historial todavía."
                        PoolType.UNANSWERED_ONLY -> "Ya has contestado todas las preguntas del banco (OK o KO)."
                        PoolType.ALL -> "No hay preguntas disponibles."
                    }
                )
            )
        }

        val selectedQuestions: List<QuestionItem> = when (selectionType) {
            SelectionType.RANDOM -> {
                val capped = randomCount.coerceIn(1, candidatePool.size)
                candidatePool.shuffled().take(capped)
            }
            SelectionType.ALL_QUESTIONS -> {
                if (shuffleAllQuestions) candidatePool.shuffled() else candidatePool
            }
        }

        val now = System.currentTimeMillis()
        val sessionId = "sess_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val questionNums = selectedQuestions.map { it.number }

        val entity = TestSessionEntity(
            sessionId = sessionId,
            mode = mode.name,
            poolType = poolType.name,
            selectionType = selectionType.name,
            questionNumbersJson = cloudSync.encodeIntList(questionNums),
            currentIndex = 0,
            answersJson = "{}",
            revealedNumbersJson = "[]",
            displayLanguage = DisplayLanguage.EN.name,
            completed = false,
            createdAt = now,
            updatedAt = now,
        )

        dao.closeOtherIncompleteSessions(keepSessionId = sessionId, updatedAt = now)
        dao.upsertSession(entity)
        pushSessionInBackground(entity)
        return Result.success(sessionId)
    }

    suspend fun updateSessionAnswer(
        sessionId: String,
        questionNumber: Int,
        normalizedAnswer: String,
    ) {
        val current = dao.getSessionByIdOnce(sessionId) ?: return
        if (current.completed) return
        val answers = cloudSync.decodeAnswersMap(current.answersJson).toMutableMap()
        if (normalizedAnswer.isBlank()) {
            answers.remove(questionNumber.toString())
        } else {
            answers[questionNumber.toString()] = normalizedAnswer
        }
        val updated = current.copy(
            answersJson = cloudSync.encodeAnswersMap(answers),
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertSession(updated)
        pushSessionInBackground(updated)
    }

    suspend fun updateSessionIndex(sessionId: String, newIndex: Int) {
        val current = dao.getSessionByIdOnce(sessionId) ?: return
        val qNums = cloudSync.decodeIntList(current.questionNumbersJson)
        if (qNums.isEmpty()) return
        val clamped = newIndex.coerceIn(0, qNums.lastIndex)
        if (current.currentIndex == clamped) return
        val updated = current.copy(
            currentIndex = clamped,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertSession(updated)
        if (!updated.completed) {
            pushSessionInBackground(updated)
        }
    }

    suspend fun updateSessionLanguage(sessionId: String, language: DisplayLanguage) {
        val current = dao.getSessionByIdOnce(sessionId) ?: return
        if (current.displayLanguage == language.name) return
        val updated = current.copy(
            displayLanguage = language.name,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertSession(updated)
        if (!updated.completed) {
            pushSessionInBackground(updated)
        }
    }

    suspend fun revealPracticeAnswer(sessionId: String, questionNumber: Int) {
        val current = dao.getSessionByIdOnce(sessionId) ?: return
        val bank = _questionBank.value ?: return
        val question = bank.questionsByNumber[questionNumber] ?: return

        val revealed = cloudSync.decodeIntList(current.revealedNumbersJson).toMutableSet()
        val alreadyRevealed = !revealed.add(questionNumber)
        val now = System.currentTimeMillis()
        val updatedSession = current.copy(
            revealedNumbersJson = cloudSync.encodeIntList(revealed.sorted()),
            updatedAt = now,
        )
        dao.upsertSession(updatedSession)
        if (!updatedSession.completed) {
            pushSessionInBackground(updatedSession)
        }

        if (!alreadyRevealed) {
            val answers = cloudSync.decodeAnswersMap(current.answersJson)
            val selected = answers[questionNumber.toString()]
            val isCorrect = QuestionEvaluation.isSelectionCorrect(question, selected)
            recordAutomaticOutcome(questionNumber = questionNumber, isCorrect = isCorrect, now = now)
        }
    }

    suspend fun completeSession(sessionId: String) {
        val current = dao.getSessionByIdOnce(sessionId) ?: return
        if (current.completed) return
        val bank = _questionBank.value
        val qNums = cloudSync.decodeIntList(current.questionNumbersJson)
        val answers = cloudSync.decodeAnswersMap(current.answersJson)
        val revealed = cloudSync.decodeIntList(current.revealedNumbersJson).toSet()
        val now = System.currentTimeMillis()

        if (bank != null) {
            val updatedEntities = mutableListOf<QuestionProgressEntity>()
            for (qNum in qNums) {
                if (qNum in revealed) continue
                val question = bank.questionsByNumber[qNum] ?: continue
                val selected = answers[qNum.toString()]
                if (selected.isNullOrBlank()) continue
                val isCorrect = QuestionEvaluation.isSelectionCorrect(question, selected)
                val existing = dao.getProgressForQuestion(qNum)
                updatedEntities += computeAutomaticOutcomeEntity(qNum, existing, isCorrect, now)
            }
            if (updatedEntities.isNotEmpty()) {
                dao.upsertProgressList(updatedEntities)
                updatedEntities.forEach { pushProgressInBackground(it) }
            }
        }

        val completedSession = current.copy(
            completed = true,
            updatedAt = now,
        )
        dao.upsertSession(completedSession)
        pushSessionInBackground(completedSession)
    }

    suspend fun applyManualOverride(
        questionNumber: Int,
        override: ManualOverride,
    ) {
        val existing = dao.getProgressForQuestion(questionNumber)
        val now = System.currentTimeMillis()
        val updated = when (override) {
            ManualOverride.FORCED_FAILED -> QuestionProgressEntity(
                questionNumber = questionNumber,
                everFailed = true,
                currentStatus = QuestionOutcomeStatus.FAILED.name,
                manualOverride = ManualOverride.FORCED_FAILED.name,
                attempts = existing?.attempts ?: 0,
                correctCount = existing?.correctCount ?: 0,
                updatedAt = now,
            )
            ManualOverride.FORCED_CORRECT -> QuestionProgressEntity(
                questionNumber = questionNumber,
                everFailed = existing?.everFailed ?: false,
                currentStatus = QuestionOutcomeStatus.CORRECT.name,
                manualOverride = ManualOverride.FORCED_CORRECT.name,
                attempts = existing?.attempts ?: 0,
                correctCount = existing?.correctCount ?: 0,
                updatedAt = now,
            )
            ManualOverride.NONE -> QuestionProgressEntity(
                questionNumber = questionNumber,
                everFailed = existing?.everFailed ?: false,
                currentStatus = existing?.currentStatus ?: QuestionOutcomeStatus.UNSEEN.name,
                manualOverride = ManualOverride.NONE.name,
                attempts = existing?.attempts ?: 0,
                correctCount = existing?.correctCount ?: 0,
                updatedAt = now,
            )
        }
        dao.upsertProgress(updated)
        pushProgressInBackground(updated)
    }

    private suspend fun recordAutomaticOutcome(
        questionNumber: Int,
        isCorrect: Boolean,
        now: Long,
    ) {
        val existing = dao.getProgressForQuestion(questionNumber)
        val updated = computeAutomaticOutcomeEntity(questionNumber, existing, isCorrect, now)
        dao.upsertProgress(updated)
        pushProgressInBackground(updated)
    }

    private fun computeAutomaticOutcomeEntity(
        questionNumber: Int,
        existing: QuestionProgressEntity?,
        isCorrect: Boolean,
        now: Long,
    ): QuestionProgressEntity {
        val prevOverride = QuestionEvaluation.parseManualOverride(existing?.manualOverride)
        val nextOverride = when {
            !isCorrect -> ManualOverride.NONE
            prevOverride == ManualOverride.FORCED_FAILED -> ManualOverride.FORCED_FAILED
            else -> prevOverride
        }
        val nextStatus = when {
            !isCorrect -> QuestionOutcomeStatus.FAILED.name
            nextOverride == ManualOverride.FORCED_FAILED -> QuestionOutcomeStatus.FAILED.name
            else -> QuestionOutcomeStatus.CORRECT.name
        }
        return QuestionProgressEntity(
            questionNumber = questionNumber,
            everFailed = (existing?.everFailed ?: false) || !isCorrect,
            currentStatus = nextStatus,
            manualOverride = nextOverride.name,
            attempts = (existing?.attempts ?: 0) + 1,
            correctCount = (existing?.correctCount ?: 0) + if (isCorrect) 1 else 0,
            updatedAt = now,
        )
    }

    suspend fun createTranslationReport(
        question: QuestionItem,
        affectedPart: AffectedTranslationPart,
        userNote: String,
    ) {
        val now = System.currentTimeMillis()
        val reportId = "tr_${question.number}_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val optionsEn = question.choices.joinToString("\n") { "${it.key}: ${it.textEn}" }
        val optionsEs = question.choices.joinToString("\n") { "${it.key}: ${it.textEs}" }

        val entity = TranslationReportEntity(
            reportId = reportId,
            questionNumber = question.number,
            affectedPart = affectedPart.name,
            userNote = userNote.trim().take(1000),
            questionTextEn = question.textEn.take(4000),
            questionTextEs = question.textEs.take(4000),
            optionsSnapshotEn = optionsEn.take(6000),
            optionsSnapshotEs = optionsEs.take(6000),
            status = TranslationReportStatus.OPEN.name,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertTranslationReport(entity)
        pushReportInBackground(entity)
    }

    suspend fun updateTranslationReportNote(
        reportId: String,
        affectedPart: AffectedTranslationPart,
        userNote: String,
    ) {
        val current = dao.getAllTranslationReportsOnce().firstOrNull { it.reportId == reportId } ?: return
        if (current.status == TranslationReportStatus.REVIEWED.name) return
        val updated = current.copy(
            affectedPart = affectedPart.name,
            userNote = userNote.trim().take(1000),
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertTranslationReport(updated)
        pushReportInBackground(updated)
    }

    suspend fun markTranslationReportReviewed(reportId: String) {
        val current = dao.getAllTranslationReportsOnce().firstOrNull { it.reportId == reportId } ?: return
        if (current.status == TranslationReportStatus.REVIEWED.name) return
        val updated = current.copy(
            status = TranslationReportStatus.REVIEWED.name,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertTranslationReport(updated)
        pushReportInBackground(updated)
    }

    suspend fun deleteTranslationReport(reportId: String) {
        dao.deleteTranslationReport(reportId)
        val uid = auth.currentUser?.uid
        if (!uid.isNullOrBlank()) {
            repoScope.launch {
                cloudSync.deleteTranslationReport(uid, reportId)
            }
        }
    }

    suspend fun buildTranslationExportJson(): String {
        val reports = dao.getAllTranslationReportsOnce()
        val array = JSONArray()
        for (report in reports) {
            array.put(
                JSONObject().apply {
                    put("reportId", report.reportId)
                    put("questionNumber", report.questionNumber)
                    put("affectedPart", report.affectedPart)
                    put("status", report.status)
                    put("userNote", report.userNote)
                    put("questionTextEn", report.questionTextEn)
                    put("questionTextEs", report.questionTextEs)
                    put("optionsEn", report.optionsSnapshotEn)
                    put("optionsEs", report.optionsSnapshotEs)
                    put("createdAt", report.createdAt)
                }
            )
        }
        return array.toString(2)
    }

    suspend fun syncWithCloud(): Result<String> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Inicia sesión con Google para sincronizar."))
        }
        _syncStatus.value = SyncStatusState.Syncing

        val fetchResult = cloudSync.fetchAllCloudData(uid)
        if (fetchResult.isFailure) {
            val err = fetchResult.exceptionOrNull()
            val msg = err?.localizedMessage ?: "Error al descargar datos de la nube."
            _syncStatus.value = SyncStatusState.Error(msg)
            return Result.failure(err ?: IllegalStateException(msg))
        }

        val remote = fetchResult.getOrThrow()
        var pushedCount = 0
        var pulledCount = 0

        // 1. Merge QuestionProgress
        val localProgress = dao.getAllProgressOnce().associateBy { it.questionNumber }
        val allQNums = (localProgress.keys + remote.progressByQuestion.keys).distinct()
        val progressToSaveLocally = mutableListOf<QuestionProgressEntity>()
        for (qNum in allQNums) {
            val local = localProgress[qNum]
            val rem = remote.progressByQuestion[qNum]
            when {
                local == null && rem != null -> {
                    progressToSaveLocally += QuestionProgressEntity(
                        questionNumber = rem.questionNumber.toInt(),
                        everFailed = rem.everFailed,
                        currentStatus = rem.currentStatus,
                        manualOverride = rem.manualOverride,
                        attempts = rem.attempts.toInt(),
                        correctCount = rem.correctCount.toInt(),
                        updatedAt = rem.clientUpdatedAt,
                    )
                    pulledCount++
                }
                local != null && rem == null -> {
                    if (cloudSync.pushQuestionProgress(uid, local).isSuccess) pushedCount++
                }
                local != null && rem != null -> {
                    if (rem.clientUpdatedAt > local.updatedAt) {
                        progressToSaveLocally += QuestionProgressEntity(
                            questionNumber = rem.questionNumber.toInt(),
                            everFailed = rem.everFailed,
                            currentStatus = rem.currentStatus,
                            manualOverride = rem.manualOverride,
                            attempts = rem.attempts.toInt(),
                            correctCount = rem.correctCount.toInt(),
                            updatedAt = rem.clientUpdatedAt,
                        )
                        pulledCount++
                    } else if (local.updatedAt > rem.clientUpdatedAt) {
                        if (cloudSync.pushQuestionProgress(uid, local).isSuccess) pushedCount++
                    }
                }
            }
        }
        if (progressToSaveLocally.isNotEmpty()) {
            dao.upsertProgressList(progressToSaveLocally)
        }

        // 2. Merge TestSessions
        val localSessions = dao.getAllSessionsOnce().associateBy { it.sessionId }
        val allSessionIds = (localSessions.keys + remote.sessionsById.keys).distinct()
        val sessionsToSaveLocally = mutableListOf<TestSessionEntity>()
        for (sessId in allSessionIds) {
            val local = localSessions[sessId]
            val rem = remote.sessionsById[sessId]
            when {
                local == null && rem != null -> {
                    sessionsToSaveLocally += TestSessionEntity(
                        sessionId = rem.id,
                        mode = rem.mode,
                        poolType = rem.poolType,
                        selectionType = rem.selectionType,
                        questionNumbersJson = cloudSync.encodeIntList(rem.questionNumbers.map { it.toInt() }),
                        currentIndex = rem.currentIndex.toInt(),
                        answersJson = cloudSync.encodeAnswersMap(rem.answersMap),
                        revealedNumbersJson = cloudSync.encodeIntList(rem.revealedNumbers.map { it.toInt() }),
                        displayLanguage = rem.displayLanguage,
                        completed = rem.completed,
                        createdAt = rem.createdAt?.toDate()?.time ?: rem.clientUpdatedAt,
                        updatedAt = rem.clientUpdatedAt,
                    )
                    pulledCount++
                }
                local != null && rem == null -> {
                    if (cloudSync.pushTestSession(uid, local).isSuccess) pushedCount++
                }
                local != null && rem != null -> {
                    if (rem.clientUpdatedAt > local.updatedAt) {
                        sessionsToSaveLocally += TestSessionEntity(
                            sessionId = rem.id,
                            mode = rem.mode,
                            poolType = rem.poolType,
                            selectionType = rem.selectionType,
                            questionNumbersJson = cloudSync.encodeIntList(rem.questionNumbers.map { it.toInt() }),
                            currentIndex = rem.currentIndex.toInt(),
                            answersJson = cloudSync.encodeAnswersMap(rem.answersMap),
                            revealedNumbersJson = cloudSync.encodeIntList(rem.revealedNumbers.map { it.toInt() }),
                            displayLanguage = rem.displayLanguage,
                            completed = rem.completed,
                            createdAt = local.createdAt,
                            updatedAt = rem.clientUpdatedAt,
                        )
                        pulledCount++
                    } else if (local.updatedAt > rem.clientUpdatedAt && !rem.completed) {
                        if (cloudSync.pushTestSession(uid, local).isSuccess) pushedCount++
                    }
                }
            }
        }
        if (sessionsToSaveLocally.isNotEmpty()) {
            dao.upsertSessions(sessionsToSaveLocally)
        }

        // 3. Merge TranslationReports
        val localReports = dao.getAllTranslationReportsOnce().associateBy { it.reportId }
        val allReportIds = (localReports.keys + remote.reportsById.keys).distinct()
        val reportsToSaveLocally = mutableListOf<TranslationReportEntity>()
        for (repId in allReportIds) {
            val local = localReports[repId]
            val rem = remote.reportsById[repId]
            when {
                local == null && rem != null -> {
                    reportsToSaveLocally += TranslationReportEntity(
                        reportId = rem.id,
                        questionNumber = rem.questionNumber.toInt(),
                        affectedPart = rem.affectedPart,
                        userNote = rem.userNote,
                        questionTextEn = rem.questionTextEn,
                        questionTextEs = rem.questionTextEs,
                        optionsSnapshotEn = rem.optionsSnapshotEn,
                        optionsSnapshotEs = rem.optionsSnapshotEs,
                        status = rem.status,
                        createdAt = rem.createdAt?.toDate()?.time ?: rem.clientUpdatedAt,
                        updatedAt = rem.clientUpdatedAt,
                    )
                    pulledCount++
                }
                local != null && rem == null -> {
                    if (cloudSync.pushTranslationReport(uid, local).isSuccess) pushedCount++
                }
                local != null && rem != null -> {
                    if (rem.clientUpdatedAt > local.updatedAt) {
                        reportsToSaveLocally += TranslationReportEntity(
                            reportId = rem.id,
                            questionNumber = rem.questionNumber.toInt(),
                            affectedPart = rem.affectedPart,
                            userNote = rem.userNote,
                            questionTextEn = rem.questionTextEn,
                            questionTextEs = rem.questionTextEs,
                            optionsSnapshotEn = rem.optionsSnapshotEn,
                            optionsSnapshotEs = rem.optionsSnapshotEs,
                            status = rem.status,
                            createdAt = local.createdAt,
                            updatedAt = rem.clientUpdatedAt,
                        )
                        pulledCount++
                    } else if (local.updatedAt > rem.clientUpdatedAt && rem.status != "REVIEWED") {
                        if (cloudSync.pushTranslationReport(uid, local).isSuccess) pushedCount++
                    }
                }
            }
        }
        if (reportsToSaveLocally.isNotEmpty()) {
            dao.upsertTranslationReports(reportsToSaveLocally)
        }

        val summary = "Sincronización al día ($pulledCount recibidos, $pushedCount enviados)"
        _syncStatus.value = SyncStatusState.Synced(System.currentTimeMillis(), summary)
        return Result.success(summary)
    }

    fun resetSyncStateOnSignOut() {
        _syncStatus.value = SyncStatusState.Idle
    }

    private fun pushProgressInBackground(entity: QuestionProgressEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank()) return
        repoScope.launch {
            cloudSync.pushQuestionProgress(uid, entity)
        }
    }

    private fun pushSessionInBackground(entity: TestSessionEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank()) return
        repoScope.launch {
            cloudSync.pushTestSession(uid, entity)
        }
    }

    private fun pushReportInBackground(entity: TranslationReportEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank()) return
        repoScope.launch {
            cloudSync.pushTranslationReport(uid, entity)
        }
    }

    private fun decodeSession(entity: TestSessionEntity): DecodedTestSession {
        val qNums = cloudSync.decodeIntList(entity.questionNumbersJson)
        val rawAnswers = cloudSync.decodeAnswersMap(entity.answersJson)
        val answersByQ = rawAnswers.mapNotNull { (k, v) ->
            k.toIntOrNull()?.let { it to v }
        }.toMap()
        val revealed = cloudSync.decodeIntList(entity.revealedNumbersJson).toSet()
        return DecodedTestSession(
            entity = entity,
            mode = TestMode.entries.firstOrNull { it.name == entity.mode } ?: TestMode.PRACTICE,
            poolType = PoolType.entries.firstOrNull { it.name == entity.poolType } ?: PoolType.ALL,
            selectionType = SelectionType.entries.firstOrNull { it.name == entity.selectionType }
                ?: SelectionType.RANDOM,
            questionNumbers = qNums,
            currentIndex = entity.currentIndex.coerceIn(0, (qNums.size - 1).coerceAtLeast(0)),
            answersByQuestion = answersByQ,
            revealedNumbers = revealed,
            displayLanguage = DisplayLanguage.entries.firstOrNull { it.name == entity.displayLanguage }
                ?: DisplayLanguage.EN,
            completed = entity.completed,
        )
    }
}
