package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AceDatabase
import com.example.data.local.QuestionBankLoader
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TestSessionEntity
import com.example.data.remote.GitHubExamContributor
import com.example.model.DisplayLanguage
import com.example.model.ExamCatalogEntry
import com.example.model.ExclusionReason
import com.example.model.ManualOverride
import com.example.model.QuestionEvaluation
import com.example.model.QuestionOutcomeStatus
import com.example.model.RawChoice
import com.example.model.RawQuestionEn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AceQuestionBankTest {

    @Test
    fun `loads bundled catalog, bilingual JSONs, comments, and evaluates community winner`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = QuestionBankLoader(context)
        val catalog = loader.loadBundledCatalog()
        assertTrue(catalog.any { it.id == "ace" })

        val aceEntry = catalog.first { it.id == "ace" }
        assertEquals("Associate Cloud Engineer", aceEntry.title)
        val loaded = loader.loadExam(aceEntry)
        val summary = loaded.bank

        assertEquals("ace", summary.examId)
        assertTrue(summary.hasSpanishTranslation)
        assertEquals(334, summary.totalRawCount)
        assertEquals(325, summary.eligibleQuestions.size)
        assertEquals(8, summary.tiedCount)
        assertEquals(1, summary.noVotesCount)

        // Bundled ace/comments.json includes Q#1 and Q#2
        assertTrue(loaded.commentsByQuestion[1].orEmpty().isNotEmpty())
        assertTrue(loaded.commentsByQuestion[2].orEmpty().isNotEmpty())

        val excluded367 = summary.excludedQuestions.firstOrNull { it.number == 367 }
        assertNotNull(excluded367)
        assertEquals(ExclusionReason.NO_VOTES, excluded367?.reason)

        // Question 59: community C=70, A=41, D=2 -> winner C
        val q59 = summary.questionsByNumber[59]
        assertNotNull(q59)
        assertEquals("C", q59!!.primaryWinnerAnswer)
        assertEquals(listOf("C", "A", "D"), q59.communityVotes.map { it.answerKey })
        assertEquals(listOf(70, 41, 2), q59.communityVotes.map { it.votes })
        assertTrue(q59.textFor(DisplayLanguage.EN).isNotBlank())
        assertTrue(q59.textFor(DisplayLanguage.ES).isNotBlank())

        // Question 96: multi-select BE (order-independent)
        val q96 = summary.questionsByNumber[96]
        assertNotNull(q96)
        assertTrue(q96!!.isMultiSelect)
        assertEquals(2, q96.requiredSelectionCount)
        assertTrue(QuestionEvaluation.isSelectionCorrect(q96, "EB"))
        assertFalse(QuestionEvaluation.isSelectionCorrect(q96, "BC"))
    }

    @Test
    fun `parses comments json upvotes html entities replies and selected answers`() {
        val sampleJson = """
            {
              "1": [
                {
                  "id": "c1",
                  "author": "cloud_user",
                  "date": "2024-01-10",
                  "text": "I &quot;prefer&quot; B &amp; C&#39;s approach.",
                  "selected": ["b"],
                  "upvotes": "89 times",
                  "reply": false
                },
                {
                  "id": "c2",
                  "author": "helper",
                  "date": "2024-01-11",
                  "text": "Agreed &lt;100%&gt;",
                  "selected": [],
                  "upvotes": "4 times",
                  "reply": true
                }
              ]
            }
        """.trimIndent()

        val parsed = QuestionEvaluation.parseCommentsJson(sampleJson)
        val comments = parsed[1]
        assertNotNull(comments)
        assertEquals(2, comments!!.size)

        assertEquals(89, comments[0].upvotesCount)
        assertEquals("I \"prefer\" B & C's approach.", comments[0].text)
        assertEquals(listOf("B"), comments[0].selectedAnswers)
        assertFalse(comments[0].isReply)

        assertEquals(4, comments[1].upvotesCount)
        assertEquals("Agreed <100%>", comments[1].text)
        assertTrue(comments[1].isReply)
    }

    @Test
    fun `builds single-language custom exam with explicit acceptedAnswers and empty community`() {
        val raw = listOf(
            RawQuestionEn(
                id = "pca_1",
                number = 1,
                text = "Which service fits global SQL?",
                choices = listOf(
                    RawChoice("A", "Cloud SQL"),
                    RawChoice("B", "Cloud Spanner"),
                ),
                community = emptyMap(),
                acceptedAnswers = listOf("B"),
            ),
            RawQuestionEn(
                id = "pca_2",
                number = 2,
                text = "No votes and no accepted answer",
                choices = listOf(RawChoice("A", "Opt A")),
                community = emptyMap(),
                acceptedAnswers = emptyList(),
            ),
        )

        val summary = QuestionEvaluation.buildQuestionBank(rawEn = raw, rawEs = emptyList(), examId = "pca")
        assertEquals("pca", summary.examId)
        assertFalse(summary.hasSpanishTranslation)
        assertEquals(1, summary.eligibleQuestions.size)
        assertEquals(1, summary.noVotesCount)
        assertEquals("B", summary.questionsByNumber[1]?.primaryWinnerAnswer)
        assertEquals(
            "Which service fits global SQL?",
            summary.questionsByNumber[1]?.textFor(DisplayLanguage.ES),
        )
    }

    @Test
    fun `manual overrides govern failed pool inclusion accurately`() {
        val failedAuto = QuestionProgressEntity(
            examId = "ace",
            questionNumber = 59,
            everFailed = true,
            currentStatus = QuestionOutcomeStatus.FAILED.name,
            manualOverride = ManualOverride.NONE.name,
            attempts = 1,
            correctCount = 0,
            updatedAt = 1000L,
        )
        assertTrue(QuestionEvaluation.isInFailedPool(failedAuto))

        val forcedCorrect = failedAuto.copy(
            manualOverride = ManualOverride.FORCED_CORRECT.name,
            currentStatus = QuestionOutcomeStatus.CORRECT.name,
        )
        assertFalse(QuestionEvaluation.isInFailedPool(forcedCorrect))
        assertEquals(QuestionOutcomeStatus.CORRECT, QuestionEvaluation.effectiveStatus(forcedCorrect))

        val forcedFailed = QuestionProgressEntity(
            examId = "ace",
            questionNumber = 1,
            everFailed = false,
            currentStatus = QuestionOutcomeStatus.CORRECT.name,
            manualOverride = ManualOverride.FORCED_FAILED.name,
            attempts = 1,
            correctCount = 1,
            updatedAt = 2000L,
        )
        assertTrue(QuestionEvaluation.isInFailedPool(forcedFailed))
        assertEquals(QuestionOutcomeStatus.FAILED, QuestionEvaluation.effectiveStatus(forcedFailed))
    }

    @Test
    fun `room isolates multi-exam progress and active sessions by examId`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.appDao()

        dao.upsertProgress(
            QuestionProgressEntity(
                examId = "ace",
                questionNumber = 1,
                everFailed = false,
                currentStatus = QuestionOutcomeStatus.CORRECT.name,
                manualOverride = ManualOverride.NONE.name,
                attempts = 1,
                correctCount = 1,
                updatedAt = 1000L,
            ),
        )
        dao.upsertProgress(
            QuestionProgressEntity(
                examId = "pca",
                questionNumber = 1,
                everFailed = true,
                currentStatus = QuestionOutcomeStatus.FAILED.name,
                manualOverride = ManualOverride.NONE.name,
                attempts = 1,
                correctCount = 0,
                updatedAt = 2000L,
            ),
        )

        val aceProgress = dao.observeProgressByExam("guest", "ace").first()
        val pcaProgress = dao.observeProgressByExam("guest", "pca").first()
        assertEquals(1, aceProgress.size)
        assertEquals(1, pcaProgress.size)
        assertEquals(QuestionOutcomeStatus.CORRECT.name, aceProgress.first().currentStatus)
        assertEquals(QuestionOutcomeStatus.FAILED.name, pcaProgress.first().currentStatus)

        val session = TestSessionEntity(
            sessionId = "sess_resume_test",
            examId = "ace",
            mode = "PRACTICE",
            poolType = "ALL",
            selectionType = "RANDOM",
            questionNumbersJson = "[1,59,96]",
            currentIndex = 1,
            answersJson = """{"1":"C"}""",
            revealedNumbersJson = "[1]",
            displayLanguage = "ES",
            completed = false,
            createdAt = 1000L,
            updatedAt = 2000L,
        )
        dao.upsertSession(session)

        val activeAce = dao.observeActiveSessionForExam("guest", "ace").first()
        val activePca = dao.observeActiveSessionForExam("guest", "pca").first()
        assertNotNull(activeAce)
        assertNull(activePca)
        assertEquals("sess_resume_test", activeAce?.sessionId)
        assertEquals(1, activeAce?.currentIndex)
        assertEquals("ES", activeAce?.displayLanguage)
        db.close()
    }

    @Test
    fun `isUnanswered excludes OK KO attempts and manual overrides`() {
        assertTrue(QuestionEvaluation.isUnanswered(null))

        val unseen = QuestionProgressEntity(
            examId = "ace",
            questionNumber = 10,
            everFailed = false,
            currentStatus = QuestionOutcomeStatus.UNSEEN.name,
            manualOverride = ManualOverride.NONE.name,
            attempts = 0,
            correctCount = 0,
            updatedAt = 1000L,
        )
        assertTrue(QuestionEvaluation.isUnanswered(unseen))

        val ok = unseen.copy(
            currentStatus = QuestionOutcomeStatus.CORRECT.name,
            attempts = 1,
            correctCount = 1,
        )
        assertFalse(QuestionEvaluation.isUnanswered(ok))

        val ko = unseen.copy(
            everFailed = true,
            currentStatus = QuestionOutcomeStatus.FAILED.name,
            attempts = 1,
            correctCount = 0,
        )
        assertFalse(QuestionEvaluation.isUnanswered(ko))

        val forcedFailedNoAttempts = unseen.copy(
            everFailed = true,
            currentStatus = QuestionOutcomeStatus.FAILED.name,
            manualOverride = ManualOverride.FORCED_FAILED.name,
            attempts = 0,
        )
        assertFalse(QuestionEvaluation.isUnanswered(forcedFailedNoAttempts))

        val forcedCorrectNoAttempts = unseen.copy(
            currentStatus = QuestionOutcomeStatus.CORRECT.name,
            manualOverride = ManualOverride.FORCED_CORRECT.name,
            attempts = 0,
        )
        assertFalse(QuestionEvaluation.isUnanswered(forcedCorrectNoAttempts))

        val attemptsOnly = unseen.copy(attempts = 1)
        assertFalse(QuestionEvaluation.isUnanswered(attemptsOnly))
    }

    @Test
    fun `github pr contributor sanitizes branch names and merges catalog json`() {
        assertEquals(
            "professional-cloud-architect-es",
            GitHubExamContributor.sanitizeBranchName("  Professional Cloud Architect (ES)!! "),
        )
        assertEquals(
            "diseno-arquitectura-gcp",
            GitHubExamContributor.sanitizeBranchName("Diseño Arquitectura / GCP"),
        )
        assertEquals(
            "comments/associate-cloud-engineer",
            GitHubExamContributor.sanitizeBranchName("comments/Associate Cloud Engineer"),
        )
        assertEquals("nuevo-examen", GitHubExamContributor.sanitizeBranchName("   ///   "))

        assertEquals(
            "professional-cloud-architect",
            GitHubExamContributor.buildBranchName("Professional Cloud Architect", isCommentsOnly = false),
        )
        assertEquals(
            "comments/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName("Associate Cloud Engineer", isCommentsOnly = true),
        )

        // All 7 multi-file update branch combinations
        assertEquals(
            "associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = true,
                includeQuestionsEs = true,
                includeComments = true,
            ),
        )
        assertEquals(
            "comments/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = false,
                includeQuestionsEs = false,
                includeComments = true,
            ),
        )
        assertEquals(
            "asks/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = true,
                includeQuestionsEs = true,
                includeComments = false,
            ),
        )
        assertEquals(
            "eng-asks/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = true,
                includeQuestionsEs = false,
                includeComments = false,
            ),
        )
        assertEquals(
            "spa-asks/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = false,
                includeQuestionsEs = true,
                includeComments = false,
            ),
        )
        assertEquals(
            "eng-asks&comments/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = true,
                includeQuestionsEs = false,
                includeComments = true,
            ),
        )
        assertEquals(
            "spa-asks&comments/associate-cloud-engineer",
            GitHubExamContributor.buildBranchName(
                "Associate Cloud Engineer",
                includeQuestionsEn = false,
                includeQuestionsEs = true,
                includeComments = true,
            ),
        )

        assertEquals(
            "professional-cloud-architect-2",
            GitHubExamContributor.resolveNextSequentialBranch(
                "professional-cloud-architect",
                listOf("professional-cloud-architect"),
            ),
        )
        assertEquals(
            "comments/associate-cloud-engineer-3",
            GitHubExamContributor.resolveNextSequentialBranch(
                "comments/associate-cloud-engineer",
                listOf("comments/associate-cloud-engineer", "comments/associate-cloud-engineer-2"),
            ),
        )
        assertEquals(
            "eng-asks&comments/associate-cloud-engineer-2",
            GitHubExamContributor.resolveNextSequentialBranch(
                "eng-asks&comments/associate-cloud-engineer",
                listOf("eng-asks&comments/associate-cloud-engineer"),
            ),
        )
        assertEquals(
            "spa-asks&comments/associate-cloud-engineer-3",
            GitHubExamContributor.resolveNextSequentialBranch(
                "spa-asks&comments/associate-cloud-engineer",
                listOf(
                    "spa-asks&comments/associate-cloud-engineer",
                    "spa-asks&comments/associate-cloud-engineer-2",
                ),
            ),
        )

        val existingCatalog = """
            [
              {
                "id": "ace",
                "shortCode": "ACE",
                "title": "Associate Cloud Engineer",
                "provider": "Google Cloud",
                "description": "Original ACE",
                "primaryLanguage": "EN",
                "secondaryLanguage": "ES",
                "questionsPath": "./exams/ace/questions_en.json",
                "questionsEsPath": "./exams/ace/questions_es.json",
                "commentsPath": "./exams/ace/comments.json"
              }
            ]
        """.trimIndent()

        val partialAceEnOnly = ExamCatalogEntry(
            id = "ace",
            shortCode = "ACE",
            title = "Associate Cloud Engineer",
            provider = "Google Cloud",
            description = "Original ACE",
            primaryLanguage = "EN",
            secondaryLanguage = null,
            questionsPath = "./exams/ace/questions_en.json",
            questionsEsPath = null,
            commentsPath = null,
        )
        val preservedWeb = org.json.JSONArray(
            GitHubExamContributor.mergeCatalogJson(
                existingCatalogJson = existingCatalog,
                entry = partialAceEnOnly,
                isWeb = true,
                includeEs = false,
                includeComments = false,
            )
        )
        assertEquals("./exams/ace/questions_es.json", preservedWeb.getJSONObject(0).getString("questionsEsPath"))
        assertEquals("./exams/ace/comments.json", preservedWeb.getJSONObject(0).getString("commentsPath"))

        val newEntry = ExamCatalogEntry(
            id = "pca",
            shortCode = "PCA",
            title = "Professional Cloud Architect",
            provider = "Google Cloud",
            description = "Arquitectura GCP",
            primaryLanguage = "EN",
            secondaryLanguage = "ES",
            questionsPath = "/local/questions.json",
            questionsEsPath = "/local/questions_es.json",
            commentsPath = "/local/comments.json",
            isCustom = true,
            hasImportedCommentsOverride = true,
        )

        val webMerged = org.json.JSONArray(
            GitHubExamContributor.mergeCatalogJson(existingCatalog, newEntry, isWeb = true)
        )
        assertEquals(2, webMerged.length())
        assertEquals("ace", webMerged.getJSONObject(0).getString("id"))
        val webPca = webMerged.getJSONObject(1)
        assertEquals("pca", webPca.getString("id"))
        assertEquals("./exams/pca/questions_en.json", webPca.getString("questionsPath"))
        assertEquals("./exams/pca/questions_es.json", webPca.getString("questionsEsPath"))
        assertEquals("./exams/pca/comments.json", webPca.getString("commentsPath"))

        val androidMerged = org.json.JSONArray(
            GitHubExamContributor.mergeCatalogJson(webMerged.toString(), newEntry, isWeb = false)
        )
        // Updating existing id does not duplicate entries
        assertEquals(2, androidMerged.length())
        val androidPca = androidMerged.getJSONObject(1)
        assertEquals("exams/pca/questions_en.json", androidPca.getString("questionsPath"))
        assertEquals("exams/pca/comments.json", androidPca.getString("commentsPath"))
    }

    @Test
    fun `matches merged bundled exam and deduplicates exam catalog list`() {
        val bundledAce = ExamCatalogEntry(
            id = "ace",
            shortCode = "ACE",
            title = "Associate Cloud Engineer",
            provider = "Google Cloud",
            description = "Bundled ACE",
            questionsPath = "exams/ace/questions_en.json",
            isCustom = false,
        )
        val bundledPca = ExamCatalogEntry(
            id = "pca",
            shortCode = "PCA",
            title = "Professional Cloud Architect",
            provider = "Google Cloud",
            description = "Bundled PCA",
            questionsPath = "exams/pca/questions_en.json",
            isCustom = false,
        )
        val localAliasPca = ExamCatalogEntry(
            id = "pca_local_2",
            shortCode = "PCA",
            title = "  professional cloud architect ",
            provider = "Google Cloud",
            description = "Local PCA",
            questionsPath = "/local/pca/questions_en.json",
            isCustom = true,
        )
        val localSameId = bundledPca.copy(
            isCustom = true,
            hasImportedCommentsOverride = true,
        )
        val unrelatedCustom = ExamCatalogEntry(
            id = "custom_sec",
            shortCode = "PCS",
            title = "Professional Cloud Security Engineer",
            provider = "Google Cloud",
            description = "Custom",
            questionsPath = "/local/pcs/questions_en.json",
            isCustom = true,
        )

        val matchedByCodeTitle = QuestionEvaluation.findMatchingBundledExam(
            localAliasPca,
            listOf(bundledAce, bundledPca),
        )
        assertEquals("pca", matchedByCodeTitle?.id)

        assertEquals("pca", QuestionEvaluation.findMatchingBundledExam(localSameId, listOf(bundledAce, bundledPca))?.id)

        val deduped = QuestionEvaluation.deduplicateExamList(
            bundledCatalog = listOf(bundledAce, bundledPca),
            customExams = listOf(localSameId, localAliasPca, unrelatedCustom),
        )
        assertEquals(listOf("ace", "pca", "custom_sec"), deduped.map { it.id })
        assertFalse(deduped.first { it.id == "pca" }.isCustom)
        assertTrue(deduped.first { it.id == "custom_sec" }.isCustom)
    }

    @Test
    fun `room isolates user profiles adopts guest into first user and migrates exam ids`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.appDao()

        dao.upsertProgress(
            QuestionProgressEntity(
                userId = "guest",
                examId = "pca_local_1",
                questionNumber = 7,
                everFailed = false,
                currentStatus = QuestionOutcomeStatus.CORRECT.name,
                manualOverride = ManualOverride.NONE.name,
                attempts = 1,
                correctCount = 1,
                updatedAt = 1000L,
            ),
        )
        dao.upsertSession(
            TestSessionEntity(
                userId = "guest",
                sessionId = "sess_guest",
                examId = "pca_local_1",
                mode = "PRACTICE",
                poolType = "ALL",
                selectionType = "RANDOM",
                questionNumbersJson = "[7]",
                currentIndex = 0,
                answersJson = "{}",
                revealedNumbersJson = "[]",
                displayLanguage = "ES",
                completed = false,
                createdAt = 1000L,
                updatedAt = 1000L,
            ),
        )

        // First signed-in user adopts legacy/guest progress once
        dao.adoptGuestDataIntoProfile("user_a")
        assertTrue(dao.getAllProgressOnce("guest").isEmpty())
        assertEquals(1, dao.getAllProgressOnce("user_a").size)

        // Signing in a second user starts clean and does not touch user_a
        assertTrue(dao.getAllProgressOnce("user_b").isEmpty())
        dao.upsertProgress(
            QuestionProgressEntity(
                userId = "user_b",
                examId = "ace",
                questionNumber = 1,
                everFailed = true,
                currentStatus = QuestionOutcomeStatus.FAILED.name,
                manualOverride = ManualOverride.NONE.name,
                attempts = 1,
                correctCount = 0,
                updatedAt = 2000L,
            ),
        )
        assertEquals(1, dao.getAllProgressOnce("user_a").size)
        assertEquals(1, dao.getAllProgressOnce("user_b").size)
        assertTrue(dao.getAllProgressOnce("guest").isEmpty())

        // Migrating merged custom exam id preserves user_a data under canonical id
        dao.migrateExamIdAcrossUsers(fromExamId = "pca_local_1", toExamId = "pca")
        val migratedProgress = dao.observeProgressByExam("user_a", "pca").first()
        val migratedSession = dao.observeActiveSessionForExam("user_a", "pca").first()
        assertEquals(1, migratedProgress.size)
        assertEquals(7, migratedProgress.first().questionNumber)
        assertEquals("sess_guest", migratedSession?.sessionId)

        db.close()
    }

    @Test
    fun `room migration 2 to 3 preserves progress under guest profile`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_2_3.db")
        dbFile.delete()

        val sqliteDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqliteDb.execSQL(
            """
            CREATE TABLE question_progress (
                examId TEXT NOT NULL,
                questionNumber INTEGER NOT NULL,
                everFailed INTEGER NOT NULL,
                currentStatus TEXT NOT NULL,
                manualOverride TEXT NOT NULL,
                attempts INTEGER NOT NULL,
                correctCount INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                PRIMARY KEY(examId, questionNumber)
            )
            """.trimIndent(),
        )
        sqliteDb.execSQL(
            """
            INSERT INTO question_progress VALUES ('ace', 12, 0, 'CORRECT', 'NONE', 1, 1, 5000)
            """.trimIndent(),
        )
        sqliteDb.execSQL(
            """
            CREATE TABLE test_sessions (
                sessionId TEXT NOT NULL PRIMARY KEY,
                examId TEXT NOT NULL,
                mode TEXT NOT NULL,
                poolType TEXT NOT NULL,
                selectionType TEXT NOT NULL,
                questionNumbersJson TEXT NOT NULL,
                currentIndex INTEGER NOT NULL,
                answersJson TEXT NOT NULL,
                revealedNumbersJson TEXT NOT NULL,
                displayLanguage TEXT NOT NULL,
                completed INTEGER NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sqliteDb.execSQL(
            """
            CREATE TABLE translation_reports (
                reportId TEXT NOT NULL PRIMARY KEY,
                examId TEXT NOT NULL,
                questionNumber INTEGER NOT NULL,
                affectedPart TEXT NOT NULL,
                userNote TEXT NOT NULL,
                questionTextEn TEXT NOT NULL,
                questionTextEs TEXT NOT NULL,
                optionsSnapshotEn TEXT NOT NULL,
                optionsSnapshotEs TEXT NOT NULL,
                status TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        sqliteDb.version = 2
        sqliteDb.close()

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbFile.name)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(3) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) {
                            AceDatabase.MIGRATION_2_3.migrate(db)
                        }
                    })
                    .build(),
            )
            .writableDatabase

        val cursor = supportDb.query("SELECT userId, examId, questionNumber, currentStatus FROM question_progress")
        assertTrue(cursor.moveToFirst())
        assertEquals("guest", cursor.getString(0))
        assertEquals("ace", cursor.getString(1))
        assertEquals(12, cursor.getInt(2))
        assertEquals("CORRECT", cursor.getString(3))
        cursor.close()
        supportDb.close()
        dbFile.delete()
    }

    @Test
    fun `recent-first ordering 2x random window exact descending and topic filtering work together`() {
        val pool = (1..100).map { num ->
            val topic = when {
                num % 2 == 0 -> "2"
                num % 3 == 0 -> "10"
                else -> "1"
            }
            com.example.model.QuestionItem(
                number = num,
                topic = topic,
                sourceUrl = "",
                textEn = "Q$num",
                textEs = "Q$num",
                choices = emptyList(),
                communityVotes = emptyList(),
                totalCommunityVotes = 1,
                acceptedAnswers = listOf("A"),
                primaryWinnerAnswer = "A",
                commentsCount = 0,
                requiredSelectionCount = 1,
                hasExternalDiagramPlaceholder = false,
                hasMultiPromptSingleVoteNote = false,
            )
        }

        assertEquals(listOf("1", "2", "10"), QuestionEvaluation.extractAvailableTopics(pool))
        assertEquals(1, QuestionEvaluation.extractAvailableTopics(pool.take(1)).size)

        // Rule 2: ALL_QUESTIONS + recentFirst=true (no shuffle) -> 100 down to 1
        val allDesc = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = pool,
            selectionType = com.example.model.SelectionType.ALL_QUESTIONS,
            requestedCount = 100,
            shuffleAllQuestions = false,
            recentFirst = true,
        )
        assertEquals(100, allDesc.size)
        assertEquals(100, allDesc.first().number)
        assertEquals(1, allDesc.last().number)

        // Rule 3: RANDOM + recentFirst=true + count=25 -> strictly shuffles top 50 (51..100)
        var capturedWindow25 = emptyList<Int>()
        val picked25 = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = pool,
            selectionType = com.example.model.SelectionType.RANDOM,
            requestedCount = 25,
            shuffleAllQuestions = false,
            recentFirst = true,
            randomizeSelection = true,
            shuffler = { list ->
                capturedWindow25 = list.map { it.number }
                list.reversed()
            },
        )
        assertEquals(50, capturedWindow25.size)
        assertEquals(51, capturedWindow25.min())
        assertEquals(100, capturedWindow25.max())
        assertEquals(25, picked25.size)
        assertTrue(picked25.all { it.number >= 51 })

        // Rule 3: RANDOM + recentFirst=true + count=10 -> strictly top 20 (81..100)
        var capturedWindow10 = emptyList<Int>()
        val picked10 = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = pool,
            selectionType = com.example.model.SelectionType.RANDOM,
            requestedCount = 10,
            shuffleAllQuestions = false,
            recentFirst = true,
            randomizeSelection = true,
            shuffler = { list ->
                capturedWindow10 = list.map { it.number }
                list
            },
        )
        assertEquals(20, capturedWindow10.size)
        assertEquals(81, capturedWindow10.min())
        assertEquals(100, capturedWindow10.max())
        assertEquals(10, picked10.size)

        // Rule 4: Non-random + recentFirst=true + count=5 -> exact top 5 descending
        val exact5 = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = pool,
            selectionType = com.example.model.SelectionType.RANDOM,
            requestedCount = 5,
            shuffleAllQuestions = false,
            recentFirst = true,
            randomizeSelection = false,
        )
        assertEquals(listOf(100, 99, 98, 97, 96), exact5.map { it.number })

        // Combined: topics ["2", "10"] + recentFirst=true + exact top 4
        val topicFiltered = QuestionEvaluation.filterQuestionsByTopics(pool, setOf("2", "10"))
        val topicRecent4 = QuestionEvaluation.selectQuestionsForSession(
            candidatePool = topicFiltered,
            selectionType = com.example.model.SelectionType.RANDOM,
            requestedCount = 4,
            shuffleAllQuestions = false,
            recentFirst = true,
            randomizeSelection = false,
        )
        assertEquals(listOf(100, 99, 98, 96), topicRecent4.map { it.number })
    }
}
