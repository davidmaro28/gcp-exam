package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AceDatabase
import com.example.data.local.QuestionBankLoader
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TestSessionEntity
import com.example.model.DisplayLanguage
import com.example.model.ExclusionReason
import com.example.model.ManualOverride
import com.example.model.QuestionEvaluation
import com.example.model.QuestionOutcomeStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AceQuestionBankTest {

    @Test
    fun `loads bilingual JSONs excludes ties and noVotes and evaluates community winner`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val summary = QuestionBankLoader(context).loadBank()

        assertEquals(334, summary.totalRawCount)
        assertEquals(325, summary.eligibleQuestions.size)
        assertEquals(8, summary.tiedCount)
        assertEquals(1, summary.noVotesCount)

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
    fun `manual overrides govern failed pool inclusion accurately`() {
        val failedAuto = QuestionProgressEntity(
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
    fun `room persists incomplete session for exact resume`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.appDao()

        val session = TestSessionEntity(
            sessionId = "sess_resume_test",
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

        val active = dao.observeActiveSession().first()
        assertNotNull(active)
        assertEquals("sess_resume_test", active?.sessionId)
        assertEquals(1, active?.currentIndex)
        assertEquals("ES", active?.displayLanguage)
        db.close()
    }

    @Test
    fun `isUnanswered excludes OK KO attempts and manual overrides`() {
        assertTrue(QuestionEvaluation.isUnanswered(null))

        val unseen = QuestionProgressEntity(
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
}
