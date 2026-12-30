package com.example.data

import android.content.Context
import android.net.Uri
import com.example.data.local.AceDatabase
import com.example.data.local.AppDao
import com.example.data.local.CustomExamEntity
import com.example.data.local.QuestionBankLoader
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TestSessionEntity
import com.example.data.local.TranslationReportEntity
import com.example.data.remote.CloudSyncRepository
import com.example.data.remote.GitHubExamContributor
import com.example.data.remote.GitHubPrResult
import com.example.data.remote.ProgressKey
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
import com.example.model.TranslationReportStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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
    val examId: String,
    val mode: TestMode,
    val poolType: PoolType,
    val selectionType: SelectionType,
    val questionNumbers: List<Int>,
    val currentIndex: Int,
    val answersByQuestion: Map<Int, String>,
    val revealedNumbers: Set<Int>,
    val deferredNumbers: Set<Int> = emptySet(),
    val displayLanguage: DisplayLanguage,
    val completed: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AceRepository(
    context: Context,
    private val dao: AppDao = AceDatabase.getInstance(context).appDao(),
    private val loader: QuestionBankLoader = QuestionBankLoader(context),
    private val cloudSync: CloudSyncRepository = CloudSyncRepository(context),
    private val gitHubContributor: GitHubExamContributor = GitHubExamContributor(context),
    private val auth: FirebaseAuth = Firebase.auth,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeUserId = MutableStateFlow(resolveProfileId(runCatching { auth.currentUser?.uid }.getOrNull()))
    val activeProfileId: StateFlow<String> = _activeUserId.asStateFlow()

    private val _selectedExamId = MutableStateFlow<String?>(null)
    val selectedExamId: StateFlow<String?> = _selectedExamId.asStateFlow()

    private val _hasInitialized = MutableStateFlow(false)
    val hasInitialized: StateFlow<Boolean> = _hasInitialized.asStateFlow()

    private val _bundledCatalog = MutableStateFlow<List<ExamCatalogEntry>>(emptyList())
    private val _commentsRefreshTick = MutableStateFlow(0)

    val availableExams: StateFlow<List<ExamCatalogEntry>> = combine(
        _bundledCatalog,
        dao.observeCustomExams(),
        _commentsRefreshTick,
    ) { bundled, customList, _ ->
        val bundledRefreshed = bundled.map { entry ->
            val hasLocalEs = loader.hasLocalQuestionsEsFile(entry.id)
            entry.copy(
                secondaryLanguage = if (hasLocalEs) (entry.secondaryLanguage ?: "ES") else entry.secondaryLanguage,
                hasImportedCommentsOverride = loader.hasLocalCommentsFile(entry.id),
                hasLocalQuestionsOverride = loader.hasLocalQuestionsFile(entry.id),
                hasLocalQuestionsEsOverride = hasLocalEs,
            )
        }
        val customEntries = customList.map { c ->
            ExamCatalogEntry(
                id = c.examId,
                shortCode = c.shortCode,
                title = c.title,
                provider = c.provider,
                description = c.description,
                primaryLanguage = c.primaryLanguage,
                secondaryLanguage = c.secondaryLanguage,
                questionsPath = loader.importedQuestionsFile(c.examId).absolutePath,
                questionsEsPath = if (c.hasEsTranslation) loader.importedQuestionsEsFile(c.examId).absolutePath else null,
                commentsPath = if (c.hasCommentsFile) loader.importedCommentsFile(c.examId).absolutePath else null,
                isCustom = true,
                hasImportedCommentsOverride = loader.hasLocalCommentsFile(c.examId),
            )
        }
        QuestionEvaluation.deduplicateExamList(bundledRefreshed, customEntries)
    }.stateIn(repoScope, SharingStarted.Eagerly, emptyList())

    val activeExam: StateFlow<ExamCatalogEntry?> = combine(
        availableExams,
        _selectedExamId,
    ) { exams, selId ->
        if (selId.isNullOrBlank()) null else exams.firstOrNull { it.id == selId }
    }.stateIn(repoScope, SharingStarted.Eagerly, null)

    private val _questionBank = MutableStateFlow<QuestionBankSummary?>(null)
    val questionBank: StateFlow<QuestionBankSummary?> = _questionBank.asStateFlow()

    private val _commentsByQuestion = MutableStateFlow<Map<Int, List<QuestionComment>>>(emptyMap())
    val commentsByQuestion: StateFlow<Map<Int, List<QuestionComment>>> = _commentsByQuestion.asStateFlow()

    private val _hasImportedCommentsOverride = MutableStateFlow(false)
    val hasImportedCommentsOverride: StateFlow<Boolean> = _hasImportedCommentsOverride.asStateFlow()

    private val _bankLoadError = MutableStateFlow<String?>(null)
    val bankLoadError: StateFlow<String?> = _bankLoadError.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatusState>(SyncStatusState.Idle)
    val syncStatus: StateFlow<SyncStatusState> = _syncStatus.asStateFlow()

    val allProgressByExam: StateFlow<Map<String, List<QuestionProgressEntity>>> =
        _activeUserId.flatMapLatest { uid ->
            dao.observeAllProgress(uid)
        }
            .map { list -> list.groupBy { it.examId.ifBlank { DEFAULT_EXAM_ID } } }
            .stateIn(repoScope, SharingStarted.Eagerly, emptyMap())

    val progressByQuestion: StateFlow<Map<Int, QuestionProgressEntity>> =
        combine(_activeUserId, _selectedExamId) { uid, examId -> uid to examId }
            .flatMapLatest { (uid, examId) ->
                if (examId.isNullOrBlank()) {
                    flowOf(emptyList())
                } else {
                    dao.observeProgressByExam(uid, examId)
                }
            }
            .map { list -> list.associateBy { it.questionNumber } }
            .stateIn(repoScope, SharingStarted.Eagerly, emptyMap())

    val activeSession: Flow<DecodedTestSession?> =
        combine(_activeUserId, _selectedExamId) { uid, examId -> uid to examId }
            .flatMapLatest { (uid, examId) ->
                if (examId.isNullOrBlank()) {
                    flowOf(null)
                } else {
                    dao.observeActiveSessionForExam(uid, examId)
                }
            }
            .map { entity -> entity?.let(::decodeSession) }

    val allActiveSessionsByExam: Flow<Map<String, DecodedTestSession>> =
        _activeUserId.flatMapLatest { uid ->
            dao.observeAllIncompleteSessions(uid)
        }
            .map { sessions ->
                val result = LinkedHashMap<String, DecodedTestSession>()
                for (s in sessions) {
                    val eid = s.examId.ifBlank { DEFAULT_EXAM_ID }
                    if (!result.containsKey(eid)) {
                        result[eid] = decodeSession(s)
                    }
                }
                result
            }

    val translationReports: Flow<List<TranslationReportEntity>> =
        combine(_activeUserId, _selectedExamId) { uid, examId -> uid to examId }
            .flatMapLatest { (uid, examId) ->
                if (examId.isNullOrBlank()) {
                    dao.observeAllTranslationReports(uid)
                } else {
                    dao.observeTranslationReportsByExam(uid, examId)
                }
            }

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val nextUid = firebaseAuth.currentUser?.uid
        val nextProfile = resolveProfileId(nextUid)
        if (_hasInitialized.value && nextProfile != _activeUserId.value) {
            repoScope.launch {
                onAuthUserChanged(nextUid)
            }
        }
    }

    init {
        runCatching { auth.addAuthStateListener(authStateListener) }
        repoScope.launch {
            initializeCatalogAndDefaultExam()
        }
    }

    private suspend fun initializeCatalogAndDefaultExam() {
        try {
            val bundled = loader.loadBundledCatalog()
            _bundledCatalog.value = bundled

            val initialProfile = resolveProfileId(runCatching { auth.currentUser?.uid }.getOrNull())
            _activeUserId.value = initialProfile

            if (!prefs.getBoolean(PREF_LEGACY_PROFILE_MIGRATED, false)) {
                val legacySelected = prefs.getString(PREF_SELECTED_EXAM_ID, null)?.takeIf { it.isNotBlank() }
                if (initialProfile != GUEST_PROFILE_ID) {
                    dao.adoptGuestDataIntoProfile(initialProfile)
                }
                if (legacySelected != null && prefs.getString(selectedExamPrefKey(initialProfile), null).isNullOrBlank()) {
                    prefs.edit().putString(selectedExamPrefKey(initialProfile), legacySelected).apply()
                }
                prefs.edit()
                    .remove(PREF_SELECTED_EXAM_ID)
                    .putBoolean(PREF_LEGACY_PROFILE_MIGRATED, true)
                    .apply()
            }

            reconcileCustomExamsWithCatalog(bundled)

            val savedId = prefs.getString(selectedExamPrefKey(initialProfile), null)?.takeIf { it.isNotBlank() }
            val customExams = dao.getCustomExamsOnce()
            val allIds = bundled.map { it.id } + customExams.map { it.examId }
            val validSavedId = savedId?.takeIf { it in allIds }

            if (validSavedId != null) {
                _selectedExamId.value = validSavedId
                loadExamByIdInternal(validSavedId)
            } else {
                _selectedExamId.value = null
            }
            _bankLoadError.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _bankLoadError.value = e.localizedMessage ?: "No se pudo cargar el catálogo de exámenes."
        } finally {
            _hasInitialized.value = true
        }
    }

    private suspend fun reconcileCustomExamsWithCatalog(bundled: List<ExamCatalogEntry>) {
        if (bundled.isEmpty()) return
        var anyChange = false
        val customList = dao.getCustomExamsOnce()
        for (custom in customList) {
            val customEntry = ExamCatalogEntry(
                id = custom.examId,
                shortCode = custom.shortCode,
                title = custom.title,
                provider = custom.provider,
                description = custom.description,
                isCustom = true,
            )
            val match = QuestionEvaluation.findMatchingBundledExam(customEntry, bundled) ?: continue
            anyChange = true

            if (custom.examId != match.id) {
                dao.migrateExamIdAcrossUsers(custom.examId, match.id)
                val editor = prefs.edit()
                for ((prefKey, prefVal) in prefs.all) {
                    if (prefKey.startsWith(PREF_SELECTED_EXAM_PREFIX) && prefVal == custom.examId) {
                        editor.putString(prefKey, match.id)
                    }
                }
                editor.apply()
            }

            val localCommentsText = loader.readLocalCommentsRawText(custom.examId)
            val bundledCommentsText = loader.readBundledCommentsRawText(match)
            val shouldDropLocalComments = !match.commentsPath.isNullOrBlank() && (
                custom.hasCommentsFile ||
                    (localCommentsText != null && bundledCommentsText != null &&
                        localCommentsText.trim() == bundledCommentsText.trim())
                )
            if (!shouldDropLocalComments && localCommentsText != null && custom.examId != match.id) {
                loader.copyLocalCommentsIfPresent(custom.examId, match.id)
            }
            dao.deleteCustomExam(custom.examId)
            loader.deleteImportedExamFiles(custom.examId)
        }

        for (b in bundled) {
            if (!b.commentsPath.isNullOrBlank() && loader.hasLocalCommentsFile(b.id)) {
                val localText = loader.readLocalCommentsRawText(b.id)
                val bundledText = loader.readBundledCommentsRawText(b)
                if (localText != null && bundledText != null && localText.trim() == bundledText.trim()) {
                    loader.clearImportedComments(b.id)
                    anyChange = true
                }
            }
            if (loader.cleanupMatchingLocalQuestions(b)) {
                anyChange = true
            }
        }

        if (anyChange) {
            _commentsRefreshTick.value += 1
        }
    }

    suspend fun onAuthUserChanged(uid: String?) {
        val nextProfile = resolveProfileId(uid)
        if (nextProfile == _activeUserId.value) return
        _activeUserId.value = nextProfile
        _syncStatus.value = SyncStatusState.Idle
        _questionBank.value = null
        _commentsByQuestion.value = emptyMap()
        _hasImportedCommentsOverride.value = false
        _bankLoadError.value = null

        val savedId = prefs.getString(selectedExamPrefKey(nextProfile), null)?.takeIf { it.isNotBlank() }
        val allIds = availableExams.value.map { it.id }.toSet()
        if (savedId != null && savedId in allIds) {
            _selectedExamId.value = savedId
            loadExamByIdInternal(savedId)
        } else {
            _selectedExamId.value = null
        }
    }

    suspend fun selectExam(examId: String): Result<Unit> {
        val cleanId = examId.trim()
        prefs.edit().putString(selectedExamPrefKey(_activeUserId.value), cleanId).apply()
        _selectedExamId.value = cleanId
        return loadExamByIdInternal(cleanId)
    }

    private suspend fun loadExamByIdInternal(examId: String): Result<Unit> {
        return try {
            val bundled = _bundledCatalog.value.ifEmpty {
                loader.loadBundledCatalog().also { _bundledCatalog.value = it }
            }
            val customList = dao.getCustomExamsOnce().map { c ->
                ExamCatalogEntry(
                    id = c.examId,
                    shortCode = c.shortCode,
                    title = c.title,
                    provider = c.provider,
                    description = c.description,
                    primaryLanguage = c.primaryLanguage,
                    secondaryLanguage = c.secondaryLanguage,
                    questionsPath = loader.importedQuestionsFile(c.examId).absolutePath,
                    questionsEsPath = if (c.hasEsTranslation) loader.importedQuestionsEsFile(c.examId).absolutePath else null,
                    commentsPath = if (c.hasCommentsFile) loader.importedCommentsFile(c.examId).absolutePath else null,
                    isCustom = true,
                    hasImportedCommentsOverride = loader.hasLocalCommentsFile(c.examId),
                )
            }
            val entry = QuestionEvaluation.deduplicateExamList(bundled, customList)
                .firstOrNull { it.id == examId }
                ?: throw IllegalStateException("No se encontró el examen '$examId'.")

            _questionBank.value = null
            _commentsByQuestion.value = emptyMap()
            _bankLoadError.value = null

            val loaded = loader.loadExam(entry)
            _questionBank.value = loaded.bank
            _commentsByQuestion.value = loaded.commentsByQuestion
            _hasImportedCommentsOverride.value = loaded.hasImportedCommentsOverride
            _bankLoadError.value = null
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _bankLoadError.value = e.localizedMessage ?: "No se pudo cargar el banco de preguntas."
            Result.failure(e)
        }
    }

    suspend fun importCommentsForExam(examId: String, uri: Uri): Result<Int> {
        return try {
            val parsed = loader.saveImportedComments(examId, uri)
            if (_selectedExamId.value == examId) {
                loadExamByIdInternal(examId)
            }
            val custom = dao.getCustomExamsOnce().firstOrNull { it.examId == examId }
            if (custom != null) {
                dao.upsertCustomExam(
                    custom.copy(
                        hasCommentsFile = true,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            _commentsRefreshTick.value += 1
            Result.success(parsed.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importExamUpdates(
        examId: String,
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
    ): Result<Triple<Boolean, Boolean, Int>> {
        return try {
            val entry = findExamEntryForContribution(examId)
                ?: throw IllegalStateException("No se encontró el examen '$examId'.")
            val summary = loader.saveImportedExamUpdates(
                entry = entry,
                questionsEnUri = questionsEnUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )
            if (_selectedExamId.value == examId) {
                loadExamByIdInternal(examId)
            }
            val custom = dao.getCustomExamsOnce().firstOrNull { it.examId == examId }
            if (custom != null) {
                val hasEs = custom.hasEsTranslation || summary.second
                dao.upsertCustomExam(
                    custom.copy(
                        secondaryLanguage = if (hasEs) "ES" else custom.secondaryLanguage,
                        hasEsTranslation = hasEs,
                        hasCommentsFile = custom.hasCommentsFile || summary.third > 0,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            _commentsRefreshTick.value += 1
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun clearLocalCommentsOverride(examId: String): Result<Unit> {
        return try {
            val custom = dao.getCustomExamsOnce().firstOrNull { it.examId == examId }
            loader.clearLocalOverrides(examId, isCustom = custom != null)
            if (_selectedExamId.value == examId) {
                loadExamByIdInternal(examId)
            }
            if (custom != null) {
                dao.upsertCustomExam(
                    custom.copy(
                        hasCommentsFile = false,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            _commentsRefreshTick.value += 1
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importCustomExam(
        title: String,
        shortCode: String,
        provider: String,
        description: String,
        questionsUri: Uri,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
    ): Result<ExamCatalogEntry> {
        return try {
            val cleanTitle = title.trim().ifBlank { "Examen personalizado" }
            val cleanCode = shortCode.trim().uppercase().take(8).ifBlank {
                cleanTitle.take(4).uppercase()
            }
            val baseId = QuestionEvaluation.sanitizeExamId(cleanCode.ifBlank { cleanTitle })
            val existingIds = availableExams.value.map { it.id }.toSet()
            var candidateId = baseId
            var suffix = 2
            while (candidateId in existingIds) {
                candidateId = "${baseId.take(34)}_$suffix"
                suffix++
            }

            val (summary, hasComments) = loader.saveImportedExamFiles(
                examId = candidateId,
                questionsUri = questionsUri,
                questionsEsUri = questionsEsUri,
                commentsUri = commentsUri,
            )

            val now = System.currentTimeMillis()
            val entity = CustomExamEntity(
                examId = candidateId,
                shortCode = cleanCode,
                title = cleanTitle,
                provider = provider.trim().ifBlank { "Personalizado" },
                description = description.trim().ifBlank {
                    "Banco importado con ${summary.eligibleQuestions.size} preguntas válidas."
                },
                primaryLanguage = "EN",
                secondaryLanguage = if (summary.hasSpanishTranslation) "ES" else null,
                hasEsTranslation = summary.hasSpanishTranslation,
                hasCommentsFile = hasComments,
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertCustomExam(entity)
            selectExam(candidateId)

            val entry = ExamCatalogEntry(
                id = entity.examId,
                shortCode = entity.shortCode,
                title = entity.title,
                provider = entity.provider,
                description = entity.description,
                primaryLanguage = entity.primaryLanguage,
                secondaryLanguage = entity.secondaryLanguage,
                questionsPath = loader.importedQuestionsFile(candidateId).absolutePath,
                questionsEsPath = if (entity.hasEsTranslation) loader.importedQuestionsEsFile(candidateId).absolutePath else null,
                commentsPath = if (entity.hasCommentsFile) loader.importedCommentsFile(candidateId).absolutePath else null,
                isCustom = true,
                hasImportedCommentsOverride = hasComments,
            )
            Result.success(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteCustomExam(examId: String) {
        val custom = dao.getCustomExamsOnce().firstOrNull { it.examId == examId } ?: return
        dao.deleteCustomExam(custom.examId)
        loader.deleteImportedExamFiles(custom.examId)
        val editor = prefs.edit()
        for ((prefKey, prefVal) in prefs.all) {
            if (prefKey.startsWith(PREF_SELECTED_EXAM_PREFIX) && prefVal == examId) {
                editor.remove(prefKey)
            }
        }
        editor.apply()
        if (_selectedExamId.value == examId) {
            _selectedExamId.value = null
            _questionBank.value = null
            _commentsByQuestion.value = emptyMap()
            _hasImportedCommentsOverride.value = false
        }
    }

    suspend fun submitExamPullRequest(
        examId: String,
        branchName: String,
        githubToken: String,
        entryOverride: ExamCatalogEntry? = null,
        isCommentsOnly: Boolean = false,
        isNewExam: Boolean = false,
        includeQuestionsEn: Boolean? = null,
        includeQuestionsEs: Boolean? = null,
        includeComments: Boolean? = null,
    ): Result<GitHubPrResult> {
        val entry = entryOverride ?: findExamEntryForContribution(examId)
            ?: return Result.failure(IllegalStateException("No se encontró el examen '$examId'."))
        return gitHubContributor.submitExamPullRequest(
            entry = entry,
            branchNameInput = branchName,
            githubToken = githubToken,
            isCommentsOnly = isCommentsOnly,
            isNewExam = isNewExam,
            includeQuestionsEn = includeQuestionsEn,
            includeQuestionsEs = includeQuestionsEs,
            includeComments = includeComments,
        )
    }

    suspend fun exportExamPrZip(
        examId: String,
        branchName: String,
        includeQuestionsEn: Boolean? = null,
        includeQuestionsEs: Boolean? = null,
        includeComments: Boolean? = null,
    ): Result<File> {
        val entry = findExamEntryForContribution(examId)
            ?: return Result.failure(IllegalStateException("No se encontró el examen '$examId'."))
        return gitHubContributor.exportPrBundleZip(
            entry = entry,
            branchNameInput = branchName,
            includeQuestionsEn = includeQuestionsEn,
            includeQuestionsEs = includeQuestionsEs,
            includeComments = includeComments,
        )
    }

    private suspend fun findExamEntryForContribution(examId: String): ExamCatalogEntry? {
        availableExams.value.firstOrNull { it.id == examId }?.let { cached ->
            return cached.copy(
                hasImportedCommentsOverride = loader.hasLocalCommentsFile(examId),
                hasLocalQuestionsOverride = !cached.isCustom && loader.hasLocalQuestionsFile(examId),
                hasLocalQuestionsEsOverride = !cached.isCustom && loader.hasLocalQuestionsEsFile(examId),
            )
        }
        val bundled = _bundledCatalog.value.ifEmpty { loader.loadBundledCatalog() }
        bundled.firstOrNull { it.id == examId }?.let { b ->
            return b.copy(
                hasImportedCommentsOverride = loader.hasLocalCommentsFile(examId),
                hasLocalQuestionsOverride = loader.hasLocalQuestionsFile(examId),
                hasLocalQuestionsEsOverride = loader.hasLocalQuestionsEsFile(examId),
            )
        }
        val c = dao.getCustomExamsOnce().firstOrNull { it.examId == examId } ?: return null
        return ExamCatalogEntry(
            id = c.examId,
            shortCode = c.shortCode,
            title = c.title,
            provider = c.provider,
            description = c.description,
            primaryLanguage = c.primaryLanguage,
            secondaryLanguage = c.secondaryLanguage,
            questionsPath = loader.importedQuestionsFile(c.examId).absolutePath,
            questionsEsPath = if (c.hasEsTranslation) loader.importedQuestionsEsFile(c.examId).absolutePath else null,
            commentsPath = if (c.hasCommentsFile) loader.importedCommentsFile(c.examId).absolutePath else null,
            isCustom = true,
            hasImportedCommentsOverride = loader.hasLocalCommentsFile(c.examId),
        )
    }

    fun observeSession(sessionId: String): Flow<DecodedTestSession?> =
        _activeUserId.flatMapLatest { uid ->
            dao.observeSessionById(uid, sessionId).map { entity -> entity?.let(::decodeSession) }
        }

    suspend fun createTestSession(
        mode: TestMode,
        poolType: PoolType,
        selectionType: SelectionType,
        randomCount: Int,
        shuffleAllQuestions: Boolean,
        recentFirst: Boolean = false,
        randomizeSelection: Boolean = true,
        selectedTopics: Set<String> = emptySet(),
    ): Result<String> {
        val userId = _activeUserId.value
        val examId = _selectedExamId.value ?: DEFAULT_EXAM_ID
        val bank = _questionBank.value ?: return Result.failure(
            IllegalStateException("El banco de preguntas aún se está cargando.")
        )
        if (bank.examId != examId) {
            return Result.failure(IllegalStateException("Sincronizando el examen seleccionado, intenta de nuevo."))
        }
        val progress = progressByQuestion.value
        val poolQuestions = when (poolType) {
            PoolType.ALL -> bank.eligibleQuestions
            PoolType.FAILED_ONLY -> bank.eligibleQuestions.filter { q ->
                QuestionEvaluation.isInFailedPool(progress[q.number])
            }
            PoolType.UNANSWERED_ONLY -> bank.eligibleQuestions.filter { q ->
                QuestionEvaluation.isUnanswered(progress[q.number])
            }
        }
        val availableTopics = QuestionEvaluation.extractAvailableTopics(bank.eligibleQuestions)
        val effectiveTopics = if (availableTopics.size > 1) {
            selectedTopics.filter { it in availableTopics }.toSet()
        } else {
            emptySet()
        }
        val candidatePool = QuestionEvaluation.filterQuestionsByTopics(poolQuestions, effectiveTopics)
        if (candidatePool.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    when {
                        effectiveTopics.isNotEmpty() -> "No hay preguntas disponibles para los topics y el filtro seleccionados."
                        poolType == PoolType.FAILED_ONLY -> "No hay preguntas falladas en tu historial todavía."
                        poolType == PoolType.UNANSWERED_ONLY -> "Ya has contestado todas las preguntas del banco (OK o KO)."
                        else -> "No hay preguntas disponibles."
                    }
                )
            )
        }

        val selectedQuestions = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = candidatePool,
            selectionType = selectionType,
            requestedCount = randomCount,
            shuffleAllQuestions = shuffleAllQuestions,
            recentFirst = recentFirst,
            randomizeSelection = randomizeSelection,
        )

        val now = System.currentTimeMillis()
        val rand = UUID.randomUUID().toString().replace("-", "").take(16)
        val sessionId = if (examId == DEFAULT_EXAM_ID) "sess_$rand" else "sess_${examId}_$rand"
        val questionNums = selectedQuestions.map { it.number }

        val entity = TestSessionEntity(
            userId = userId,
            sessionId = sessionId,
            examId = examId,
            mode = mode.name,
            poolType = poolType.name,
            selectionType = selectionType.name,
            questionNumbersJson = cloudSync.encodeIntList(questionNums),
            currentIndex = 0,
            answersJson = "{}",
            revealedNumbersJson = "[]",
            deferredNumbersJson = "[]",
            displayLanguage = DisplayLanguage.EN.name,
            completed = false,
            createdAt = now,
            updatedAt = now,
        )

        dao.closeOtherIncompleteSessions(userId = userId, examId = examId, keepSessionId = sessionId, updatedAt = now)
        dao.upsertSession(entity)
        pushSessionInBackground(entity)
        return Result.success(sessionId)
    }

    suspend fun updateSessionAnswer(
        sessionId: String,
        questionNumber: Int,
        normalizedAnswer: String,
    ) {
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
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
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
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
        val current = dao.getSessionByIdOnce(_activeUserId.value, sessionId) ?: return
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
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
        val bank = _questionBank.value ?: return
        val question = bank.questionsByNumber[questionNumber] ?: return
        val examId = current.examId.ifBlank { DEFAULT_EXAM_ID }

        val revealed = cloudSync.decodeIntList(current.revealedNumbersJson).toMutableSet()
        val deferred = cloudSync.decodeIntList(current.deferredNumbersJson).toMutableSet()
        val alreadyRevealed = !revealed.add(questionNumber)
        deferred.remove(questionNumber)
        val now = System.currentTimeMillis()
        val updatedSession = current.copy(
            revealedNumbersJson = cloudSync.encodeIntList(revealed.sorted()),
            deferredNumbersJson = cloudSync.encodeIntList(deferred.sorted()),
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
            recordAutomaticOutcome(userId = userId, examId = examId, questionNumber = questionNumber, isCorrect = isCorrect, now = now)
        }
    }

    suspend fun deferSessionQuestion(
        sessionId: String,
        questionNumber: Int,
        advanceToIndex: Int? = null,
    ) {
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
        if (current.completed) return
        val qNums = cloudSync.decodeIntList(current.questionNumbersJson)
        if (qNums.isEmpty()) return
        val revealed = cloudSync.decodeIntList(current.revealedNumbersJson).toSet()
        val deferred = cloudSync.decodeIntList(current.deferredNumbersJson).toMutableSet()
        var changed = false
        if (current.mode != TestMode.PRACTICE.name || questionNumber !in revealed) {
            changed = deferred.add(questionNumber)
        }
        val targetIndex = advanceToIndex?.coerceIn(0, qNums.lastIndex) ?: current.currentIndex
        if (!changed && targetIndex == current.currentIndex) return
        val updated = current.copy(
            deferredNumbersJson = cloudSync.encodeIntList(deferred.sorted()),
            currentIndex = targetIndex,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertSession(updated)
        pushSessionInBackground(updated)
    }

    suspend fun unmarkDeferredQuestion(
        sessionId: String,
        questionNumber: Int,
    ) {
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
        if (current.completed) return
        val deferred = cloudSync.decodeIntList(current.deferredNumbersJson).toMutableSet()
        if (!deferred.remove(questionNumber)) return
        val updated = current.copy(
            deferredNumbersJson = cloudSync.encodeIntList(deferred.sorted()),
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertSession(updated)
        pushSessionInBackground(updated)
    }

    suspend fun completeSession(sessionId: String) {
        val userId = _activeUserId.value
        val current = dao.getSessionByIdOnce(userId, sessionId) ?: return
        if (current.completed) return
        val examId = current.examId.ifBlank { DEFAULT_EXAM_ID }
        val bank = _questionBank.value?.takeIf { it.examId == examId }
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
                val existing = dao.getProgressForQuestion(userId, examId, qNum)
                updatedEntities += computeAutomaticOutcomeEntity(userId, examId, qNum, existing, isCorrect, now)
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
        examIdOverride: String? = null,
    ) {
        val userId = _activeUserId.value
        val examId = examIdOverride ?: _selectedExamId.value ?: DEFAULT_EXAM_ID
        val existing = dao.getProgressForQuestion(userId, examId, questionNumber)
        val now = System.currentTimeMillis()
        val updated = when (override) {
            ManualOverride.FORCED_FAILED -> QuestionProgressEntity(
                userId = userId,
                examId = examId,
                questionNumber = questionNumber,
                everFailed = true,
                currentStatus = QuestionOutcomeStatus.FAILED.name,
                manualOverride = ManualOverride.FORCED_FAILED.name,
                attempts = existing?.attempts ?: 0,
                correctCount = existing?.correctCount ?: 0,
                updatedAt = now,
            )
            ManualOverride.FORCED_CORRECT -> QuestionProgressEntity(
                userId = userId,
                examId = examId,
                questionNumber = questionNumber,
                everFailed = existing?.everFailed ?: false,
                currentStatus = QuestionOutcomeStatus.CORRECT.name,
                manualOverride = ManualOverride.FORCED_CORRECT.name,
                attempts = existing?.attempts ?: 0,
                correctCount = existing?.correctCount ?: 0,
                updatedAt = now,
            )
            ManualOverride.NONE -> QuestionProgressEntity(
                userId = userId,
                examId = examId,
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
        userId: String,
        examId: String,
        questionNumber: Int,
        isCorrect: Boolean,
        now: Long,
    ) {
        val existing = dao.getProgressForQuestion(userId, examId, questionNumber)
        val updated = computeAutomaticOutcomeEntity(userId, examId, questionNumber, existing, isCorrect, now)
        dao.upsertProgress(updated)
        pushProgressInBackground(updated)
    }

    private fun computeAutomaticOutcomeEntity(
        userId: String,
        examId: String,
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
            userId = userId,
            examId = examId,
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
        examIdOverride: String? = null,
    ) {
        val userId = _activeUserId.value
        val examId = examIdOverride ?: _selectedExamId.value ?: DEFAULT_EXAM_ID
        val now = System.currentTimeMillis()
        val rand = UUID.randomUUID().toString().replace("-", "").take(10)
        val reportId = if (examId == DEFAULT_EXAM_ID) {
            "tr_${question.number}_$rand"
        } else {
            "tr_${examId}_${question.number}_$rand"
        }
        val optionsEn = question.choices.joinToString("\n") { "${it.key}: ${it.textEn}" }
        val optionsEs = question.choices.joinToString("\n") { "${it.key}: ${it.textEs}" }

        val entity = TranslationReportEntity(
            userId = userId,
            reportId = reportId,
            examId = examId,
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
        val userId = _activeUserId.value
        val current = dao.getAllTranslationReportsOnce(userId).firstOrNull { it.reportId == reportId } ?: return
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
        val userId = _activeUserId.value
        val current = dao.getAllTranslationReportsOnce(userId).firstOrNull { it.reportId == reportId } ?: return
        if (current.status == TranslationReportStatus.REVIEWED.name) return
        val updated = current.copy(
            status = TranslationReportStatus.REVIEWED.name,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsertTranslationReport(updated)
        pushReportInBackground(updated)
    }

    suspend fun deleteTranslationReport(reportId: String) {
        val userId = _activeUserId.value
        dao.deleteTranslationReport(userId, reportId)
        val uid = auth.currentUser?.uid
        if (!uid.isNullOrBlank()) {
            repoScope.launch {
                cloudSync.deleteTranslationReport(uid, reportId)
            }
        }
    }

    suspend fun buildTranslationExportJson(): String {
        val userId = _activeUserId.value
        val examId = _selectedExamId.value
        val reports = dao.getAllTranslationReportsOnce(userId)
            .filter { examId == null || it.examId == examId }
        val array = JSONArray()
        for (report in reports) {
            array.put(
                JSONObject().apply {
                    put("reportId", report.reportId)
                    put("examId", report.examId)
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
        onAuthUserChanged(uid)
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

        // 1. Merge QuestionProgress keyed by (examId, questionNumber) within uid profile
        val localProgress = dao.getAllProgressOnce(uid).associateBy {
            ProgressKey(it.examId.ifBlank { DEFAULT_EXAM_ID }, it.questionNumber)
        }
        val allProgressKeys = (localProgress.keys + remote.progressByKey.keys).distinct()
        val progressToSaveLocally = mutableListOf<QuestionProgressEntity>()
        for (key in allProgressKeys) {
            val local = localProgress[key]
            val rem = remote.progressByKey[key]
            when {
                local == null && rem != null -> {
                    progressToSaveLocally += QuestionProgressEntity(
                        userId = uid,
                        examId = rem.effectiveExamId(),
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
                            userId = uid,
                            examId = rem.effectiveExamId(),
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

        // 2. Merge TestSessions within uid profile
        val localSessions = dao.getAllSessionsOnce(uid).associateBy { it.sessionId }
        val allSessionIds = (localSessions.keys + remote.sessionsById.keys).distinct()
        val sessionsToSaveLocally = mutableListOf<TestSessionEntity>()
        for (sessId in allSessionIds) {
            val local = localSessions[sessId]
            val rem = remote.sessionsById[sessId]
            when {
                local == null && rem != null -> {
                    sessionsToSaveLocally += TestSessionEntity(
                        userId = uid,
                        sessionId = rem.id,
                        examId = rem.effectiveExamId(),
                        mode = rem.mode,
                        poolType = rem.poolType,
                        selectionType = rem.selectionType,
                        questionNumbersJson = cloudSync.encodeIntList(rem.questionNumbers.map { it.toInt() }),
                        currentIndex = rem.currentIndex.toInt(),
                        answersJson = cloudSync.encodeAnswersMap(rem.answersMap),
                        revealedNumbersJson = cloudSync.encodeIntList(rem.revealedNumbers.map { it.toInt() }),
                        deferredNumbersJson = cloudSync.encodeIntList(rem.deferredNumbers.map { it.toInt() }),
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
                    if (rem.clientUpdatedAt > local.updatedAt || (rem.completed && !local.completed)) {
                        sessionsToSaveLocally += TestSessionEntity(
                            userId = uid,
                            sessionId = rem.id,
                            examId = rem.effectiveExamId(),
                            mode = rem.mode,
                            poolType = rem.poolType,
                            selectionType = rem.selectionType,
                            questionNumbersJson = cloudSync.encodeIntList(rem.questionNumbers.map { it.toInt() }),
                            currentIndex = rem.currentIndex.toInt(),
                            answersJson = cloudSync.encodeAnswersMap(rem.answersMap),
                            revealedNumbersJson = cloudSync.encodeIntList(rem.revealedNumbers.map { it.toInt() }),
                            deferredNumbersJson = cloudSync.encodeIntList(rem.deferredNumbers.map { it.toInt() }),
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

        // 3. Merge TranslationReports within uid profile
        val localReports = dao.getAllTranslationReportsOnce(uid).associateBy { it.reportId }
        val allReportIds = (localReports.keys + remote.reportsById.keys).distinct()
        val reportsToSaveLocally = mutableListOf<TranslationReportEntity>()
        for (repId in allReportIds) {
            val local = localReports[repId]
            val rem = remote.reportsById[repId]
            when {
                local == null && rem != null -> {
                    reportsToSaveLocally += TranslationReportEntity(
                        userId = uid,
                        reportId = rem.id,
                        examId = rem.effectiveExamId(),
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
                    if (rem.clientUpdatedAt > local.updatedAt || (rem.status == "REVIEWED" && local.status != "REVIEWED")) {
                        reportsToSaveLocally += TranslationReportEntity(
                            userId = uid,
                            reportId = rem.id,
                            examId = rem.effectiveExamId(),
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

    suspend fun resetSyncStateOnSignOut() {
        onAuthUserChanged(null)
    }

    private fun pushProgressInBackground(entity: QuestionProgressEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank() || entity.userId != uid) return
        repoScope.launch {
            cloudSync.pushQuestionProgress(uid, entity)
        }
    }

    private fun pushSessionInBackground(entity: TestSessionEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank() || entity.userId != uid) return
        repoScope.launch {
            cloudSync.pushTestSession(uid, entity)
        }
    }

    private fun pushReportInBackground(entity: TranslationReportEntity) {
        val uid = auth.currentUser?.uid ?: return
        if (uid.isBlank() || entity.userId != uid) return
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
        val deferred = cloudSync.decodeIntList(entity.deferredNumbersJson).toSet()
        return DecodedTestSession(
            entity = entity,
            examId = entity.examId.ifBlank { DEFAULT_EXAM_ID },
            mode = TestMode.entries.firstOrNull { it.name == entity.mode } ?: TestMode.PRACTICE,
            poolType = PoolType.entries.firstOrNull { it.name == entity.poolType } ?: PoolType.ALL,
            selectionType = SelectionType.entries.firstOrNull { it.name == entity.selectionType }
                ?: SelectionType.RANDOM,
            questionNumbers = qNums,
            currentIndex = entity.currentIndex.coerceIn(0, (qNums.size - 1).coerceAtLeast(0)),
            answersByQuestion = answersByQ,
            revealedNumbers = revealed,
            deferredNumbers = deferred,
            displayLanguage = DisplayLanguage.entries.firstOrNull { it.name == entity.displayLanguage }
                ?: DisplayLanguage.EN,
            completed = entity.completed,
        )
    }

    companion object {
        const val DEFAULT_EXAM_ID = "ace"
        const val GUEST_PROFILE_ID = "guest"
        private const val PREFS_NAME = "exam_prep_prefs"
        private const val PREF_SELECTED_EXAM_ID = "selected_exam_id"
        private const val PREF_SELECTED_EXAM_PREFIX = "selected_exam_id_"
        private const val PREF_LEGACY_PROFILE_MIGRATED = "profile_migrated_v3"

        fun resolveProfileId(uid: String?): String =
            uid?.trim()?.takeIf { it.isNotEmpty() } ?: GUEST_PROFILE_ID

        private fun selectedExamPrefKey(profileId: String): String =
            "$PREF_SELECTED_EXAM_PREFIX$profileId"
    }
}
