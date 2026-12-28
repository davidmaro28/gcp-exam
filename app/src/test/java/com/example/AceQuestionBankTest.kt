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

        val aceProgress = dao.observeProgressByExam("ace").first()
        val pcaProgress = dao.observeProgressByExam("pca").first()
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

        val activeAce = dao.observeActiveSessionForExam("ace").first()
        val activePca = dao.observeActiveSessionForExam("pca").first()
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
    fun `github pr contributor sanitizes branch names, parses repo slugs, and merges catalog json`() {
        assertEquals(
            "professional-cloud-architect-es",
            GitHubExamContributor.sanitizeBranchName("  Professional Cloud Architect (ES)!! "),
        )
        assertEquals(
            "diseno-arquitectura-gcp",
            GitHubExamContributor.sanitizeBranchName("Diseño Arquitectura / GCP"),
        )
        assertEquals("nuevo-examen", GitHubExamContributor.sanitizeBranchName("   ///   "))

        val parsed = GitHubExamContributor.parseRepoSlug("https://github.com/davidmaro28/ace-prep.git")
        assertEquals("davidmaro28", parsed.owner)
        assertEquals("ace-prep", parsed.repo)
        assertEquals("davidmaro28/ace-prep", parsed.fullSlug)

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
}
