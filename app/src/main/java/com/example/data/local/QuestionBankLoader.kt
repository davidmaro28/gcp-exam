package com.example.data.local

import android.content.Context
import android.net.Uri
import com.example.model.ExamCatalogEntry
import com.example.model.QuestionBankSummary
import com.example.model.QuestionComment
import com.example.model.QuestionEvaluation
import com.example.model.RawQuestionEn
import com.example.model.RawQuestionEs
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class LoadedExamData(
    val entry: ExamCatalogEntry,
    val bank: QuestionBankSummary,
    val commentsByQuestion: Map<Int, List<QuestionComment>>,
    val hasImportedCommentsOverride: Boolean,
)

class QuestionBankLoader(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder().build()

    private fun importsRootDir(): File = File(context.filesDir, "exam_imports")

    fun examImportDir(examId: String): File = File(importsRootDir(), examId)

    fun importedCommentsFile(examId: String): File = File(examImportDir(examId), "comments.txt")

    fun importedQuestionsFile(examId: String): File = File(examImportDir(examId), "questions.json")

    fun importedQuestionsEsFile(examId: String): File = File(examImportDir(examId), "questions_es.json")

    suspend fun loadBundledCatalog(): List<ExamCatalogEntry> = withContext(Dispatchers.IO) {
        val type = Types.newParameterizedType(List::class.java, ExamCatalogEntry::class.java)
        val adapter = moshi.adapter<List<ExamCatalogEntry>>(type)
        val json = context.assets.open("exams/catalog.json").bufferedReader().use { it.readText() }
        adapter.fromJson(json).orEmpty().map { entry ->
            entry.copy(hasImportedCommentsOverride = importedCommentsFile(entry.id).exists())
        }
    }

    suspend fun loadExam(entry: ExamCatalogEntry): LoadedExamData = withContext(Dispatchers.IO) {
        val enType = Types.newParameterizedType(List::class.java, RawQuestionEn::class.java)
        val esType = Types.newParameterizedType(List::class.java, RawQuestionEs::class.java)
        val enAdapter = moshi.adapter<List<RawQuestionEn>>(enType)
        val esAdapter = moshi.adapter<List<RawQuestionEs>>(esType)

        val enJson = readPrimaryQuestionsJson(entry)
        val esJson = readSecondaryQuestionsJson(entry)

        val rawEn = enAdapter.fromJson(enJson).orEmpty()
        val rawEs = if (!esJson.isNullOrBlank()) esAdapter.fromJson(esJson).orEmpty() else emptyList()

        val bank = QuestionEvaluation.buildQuestionBank(
            rawEn = rawEn,
            rawEs = rawEs,
            examId = entry.id,
        )

        val (commentsText, isOverride) = readCommentsText(entry)
        val commentsMap = if (!commentsText.isNullOrBlank()) {
            runCatching { QuestionEvaluation.parseCommentsJson(commentsText) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        LoadedExamData(
            entry = entry.copy(hasImportedCommentsOverride = isOverride),
            bank = bank,
            commentsByQuestion = commentsMap,
            hasImportedCommentsOverride = isOverride,
        )
    }

    suspend fun loadBank(): QuestionBankSummary = withContext(Dispatchers.IO) {
        val catalog = loadBundledCatalog()
        val aceEntry = catalog.firstOrNull { it.id == "ace" } ?: catalog.first()
        loadExam(aceEntry).bank
    }

    suspend fun loadCommentsFromUri(uri: Uri): Map<Int, List<QuestionComment>> = withContext(Dispatchers.IO) {
        val text = readUriText(uri)
        QuestionEvaluation.parseCommentsJson(text)
    }

    suspend fun saveImportedComments(examId: String, uri: Uri): Map<Int, List<QuestionComment>> =
        withContext(Dispatchers.IO) {
            val text = readUriText(uri)
            val parsed = QuestionEvaluation.parseCommentsJson(text)
            require(parsed.isNotEmpty()) {
                "El archivo comments.txt no contiene comentarios válidos con formato {\"1\": [...]}."
            }
            val dir = examImportDir(examId).apply { mkdirs() }
            File(dir, "comments.txt").writeText(text)
            parsed
        }

    suspend fun saveImportedExamFiles(
        examId: String,
        questionsUri: Uri,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
    ): Pair<QuestionBankSummary, Boolean> = withContext(Dispatchers.IO) {
        val enType = Types.newParameterizedType(List::class.java, RawQuestionEn::class.java)
        val esType = Types.newParameterizedType(List::class.java, RawQuestionEs::class.java)
        val enAdapter = moshi.adapter<List<RawQuestionEn>>(enType)
        val esAdapter = moshi.adapter<List<RawQuestionEs>>(esType)

        val questionsJson = readUriText(questionsUri)
        val rawEn = enAdapter.fromJson(questionsJson).orEmpty()
        require(rawEn.isNotEmpty()) {
            "El JSON de preguntas está vacío o no tiene el formato esperado."
        }

        val questionsEsJson = questionsEsUri?.let { readUriText(it) }
        val rawEs = if (!questionsEsJson.isNullOrBlank()) {
            esAdapter.fromJson(questionsEsJson).orEmpty()
        } else {
            emptyList()
        }

        val summary = QuestionEvaluation.buildQuestionBank(
            rawEn = rawEn,
            rawEs = rawEs,
            examId = examId,
        )
        require(summary.eligibleQuestions.isNotEmpty()) {
            "No hay preguntas válidas elegibles en el archivo seleccionado."
        }

        var hasComments = false
        val commentsText = commentsUri?.let { readUriText(it) }
        if (!commentsText.isNullOrBlank()) {
            val parsedComments = QuestionEvaluation.parseCommentsJson(commentsText)
            require(parsedComments.isNotEmpty()) {
                "El archivo comments.txt adjunto no tiene formato válido."
            }
            hasComments = true
        }

        val dir = examImportDir(examId).apply { mkdirs() }
        File(dir, "questions.json").writeText(questionsJson)
        if (!questionsEsJson.isNullOrBlank()) {
            File(dir, "questions_es.json").writeText(questionsEsJson)
        }
        if (!commentsText.isNullOrBlank()) {
            File(dir, "comments.txt").writeText(commentsText)
        }

        summary to hasComments
    }

    suspend fun deleteImportedExamFiles(examId: String) = withContext(Dispatchers.IO) {
        val dir = examImportDir(examId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    private fun readPrimaryQuestionsJson(entry: ExamCatalogEntry): String {
        if (entry.isCustom) {
            val file = importedQuestionsFile(entry.id)
            if (file.exists()) return file.readText()
        }
        return context.assets.open(entry.questionsPath).bufferedReader().use { it.readText() }
    }

    private fun readSecondaryQuestionsJson(entry: ExamCatalogEntry): String? {
        if (entry.isCustom) {
            val file = importedQuestionsEsFile(entry.id)
            return if (file.exists()) file.readText() else null
        }
        val esPath = entry.questionsEsPath ?: return null
        return runCatching {
            context.assets.open(esPath).bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    private fun readCommentsText(entry: ExamCatalogEntry): Pair<String?, Boolean> {
        val overrideFile = importedCommentsFile(entry.id)
        if (overrideFile.exists()) {
            return overrideFile.readText() to true
        }
        val candidatePaths = buildList {
            if (!entry.commentsPath.isNullOrBlank()) add(entry.commentsPath)
            if (entry.id == "ace") add("comments.txt")
        }
        for (assetPath in candidatePaths) {
            val text = runCatching {
                context.assets.open(assetPath).bufferedReader().use { it.readText() }
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                return text to false
            }
        }
        return null to false
    }

    private fun readUriText(uri: Uri): String =
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")
}
