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

    fun importedCommentsFile(examId: String): File = File(examImportDir(examId), "comments.json")

    private fun existingImportedCommentsFile(examId: String): File? {
        val jsonFile = importedCommentsFile(examId)
        if (jsonFile.exists()) return jsonFile
        val legacyTxtFile = File(examImportDir(examId), "comments.txt")
        return legacyTxtFile.takeIf { it.exists() }
    }

    fun importedQuestionsFile(examId: String): File = File(examImportDir(examId), "questions.json")

    fun importedQuestionsEsFile(examId: String): File = File(examImportDir(examId), "questions_es.json")

    suspend fun loadBundledCatalog(): List<ExamCatalogEntry> = withContext(Dispatchers.IO) {
        val type = Types.newParameterizedType(List::class.java, ExamCatalogEntry::class.java)
        val adapter = moshi.adapter<List<ExamCatalogEntry>>(type)
        val json = context.assets.open("exams/catalog.json").bufferedReader().use { it.readText() }
        adapter.fromJson(json).orEmpty().map { entry ->
            entry.copy(
                hasImportedCommentsOverride = existingImportedCommentsFile(entry.id) != null,
                hasLocalQuestionsOverride = hasLocalQuestionsFile(entry.id),
                hasLocalQuestionsEsOverride = hasLocalQuestionsEsFile(entry.id),
            )
        }
    }

    suspend fun loadExam(entry: ExamCatalogEntry): LoadedExamData = withContext(Dispatchers.IO) {
        val enType = Types.newParameterizedType(List::class.java, RawQuestionEn::class.java)
        val esType = Types.newParameterizedType(List::class.java, RawQuestionEs::class.java)
        val enAdapter = moshi.adapter<List<RawQuestionEn>>(enType)
        val esAdapter = moshi.adapter<List<RawQuestionEs>>(esType)

        if (!entry.isCustom) {
            cleanupMatchingLocalQuestions(entry)
        }

        val enJson = readPrimaryQuestionsJson(entry)
        val esJson = readSecondaryQuestionsJson(entry)

        val rawEn = enAdapter.fromJson(enJson).orEmpty()
        val rawEs = if (!esJson.isNullOrBlank()) esAdapter.fromJson(esJson).orEmpty() else emptyList()

        val bank = QuestionEvaluation.buildQuestionBank(
            rawEn = rawEn,
            rawEs = rawEs,
            examId = entry.id,
        )

        val bundledRawText = readBundledCommentsRawText(entry)
        val bundledMap = if (!bundledRawText.isNullOrBlank()) {
            runCatching { QuestionEvaluation.parseCommentsJson(bundledRawText) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        var localFile = existingImportedCommentsFile(entry.id)
        if (localFile != null && !entry.isCustom && !bundledRawText.isNullOrBlank()) {
            val localRawText = runCatching { localFile.readText() }.getOrNull()
            if (localRawText != null && localRawText.trim() == bundledRawText.trim()) {
                localFile.delete()
                localFile = null
            }
        }
        val localMap = if (localFile != null) {
            runCatching { QuestionEvaluation.parseCommentsJson(localFile.readText()) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        // Merge local comments over bundled comments by questionNumber so bundled comments are never broken
        val mergedComments = LinkedHashMap<Int, List<QuestionComment>>(bundledMap.size + localMap.size)
        mergedComments.putAll(bundledMap)
        mergedComments.putAll(localMap)

        val hasLocalOverride = localFile != null && localMap.isNotEmpty()
        val hasLocalEn = !entry.isCustom && hasLocalQuestionsFile(entry.id)
        val hasLocalEs = !entry.isCustom && hasLocalQuestionsEsFile(entry.id)
        LoadedExamData(
            entry = entry.copy(
                hasImportedCommentsOverride = hasLocalOverride,
                hasLocalQuestionsOverride = hasLocalEn,
                hasLocalQuestionsEsOverride = hasLocalEs,
            ),
            bank = bank,
            commentsByQuestion = mergedComments,
            hasImportedCommentsOverride = hasLocalOverride,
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
                "El archivo comments.json no contiene comentarios válidos con formato {\"1\": [...]}."
            }
            val dir = examImportDir(examId).apply { mkdirs() }
            File(dir, "comments.json").writeText(text)
            val legacyTxt = File(dir, "comments.txt")
            if (legacyTxt.exists()) legacyTxt.delete()
            parsed
        }

    suspend fun saveImportedExamUpdates(
        entry: ExamCatalogEntry,
        questionsEnUri: Uri?,
        questionsEsUri: Uri?,
        commentsUri: Uri?,
    ): Triple<Boolean, Boolean, Int> = withContext(Dispatchers.IO) {
        require(questionsEnUri != null || questionsEsUri != null || commentsUri != null) {
            "Selecciona al menos un archivo JSON para actualizar."
        }

        val enType = Types.newParameterizedType(List::class.java, RawQuestionEn::class.java)
        val esType = Types.newParameterizedType(List::class.java, RawQuestionEs::class.java)
        val enAdapter = moshi.adapter<List<RawQuestionEn>>(enType)
        val esAdapter = moshi.adapter<List<RawQuestionEs>>(esType)

        val enText = questionsEnUri?.let { readUriText(it) }
        val rawEnNew = if (enText != null) {
            val parsed = enAdapter.fromJson(enText).orEmpty()
            require(parsed.isNotEmpty()) {
                "El archivo questions_en.json está vacío o no tiene el formato esperado."
            }
            parsed
        } else {
            null
        }

        val esText = questionsEsUri?.let { readUriText(it) }
        val rawEsNew = if (esText != null) {
            val parsed = esAdapter.fromJson(esText).orEmpty()
            require(parsed.isNotEmpty()) {
                "El archivo questions_es.json está vacío o no tiene el formato esperado."
            }
            parsed
        } else {
            null
        }

        if (rawEnNew != null || rawEsNew != null) {
            val effectiveRawEn = rawEnNew ?: enAdapter.fromJson(readPrimaryQuestionsJson(entry)).orEmpty()
            val effectiveRawEs = rawEsNew ?: readSecondaryQuestionsJson(entry)?.let { esAdapter.fromJson(it) }.orEmpty()
            val bank = QuestionEvaluation.buildQuestionBank(
                rawEn = effectiveRawEn,
                rawEs = effectiveRawEs,
                examId = entry.id,
            )
            require(bank.eligibleQuestions.isNotEmpty()) {
                "No hay preguntas válidas elegibles en el archivo seleccionado."
            }
        }

        var commentsCount = 0
        val commentsText = commentsUri?.let { readUriText(it) }
        if (commentsText != null) {
            val parsedComments = QuestionEvaluation.parseCommentsJson(commentsText)
            require(parsedComments.isNotEmpty()) {
                "El archivo comments.json no tiene comentarios válidos."
            }
            commentsCount = parsedComments.size
        }

        val dir = examImportDir(entry.id).apply { mkdirs() }
        if (enText != null) {
            File(dir, "questions.json").writeText(enText)
        }
        if (esText != null) {
            File(dir, "questions_es.json").writeText(esText)
        }
        if (commentsText != null) {
            File(dir, "comments.json").writeText(commentsText)
            val legacyTxt = File(dir, "comments.txt")
            if (legacyTxt.exists()) legacyTxt.delete()
        }

        Triple(enText != null, esText != null, commentsCount)
    }

    suspend fun clearImportedComments(examId: String) = withContext(Dispatchers.IO) {
        val dir = examImportDir(examId)
        File(dir, "comments.json").takeIf { it.exists() }?.delete()
        File(dir, "comments.txt").takeIf { it.exists() }?.delete()
    }

    suspend fun clearLocalOverrides(examId: String, isCustom: Boolean) = withContext(Dispatchers.IO) {
        clearImportedComments(examId)
        if (!isCustom) {
            importedQuestionsFile(examId).takeIf { it.exists() }?.delete()
            importedQuestionsEsFile(examId).takeIf { it.exists() }?.delete()
        }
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
                "El archivo comments.json adjunto no tiene formato válido."
            }
            hasComments = true
        }

        val dir = examImportDir(examId).apply { mkdirs() }
        File(dir, "questions.json").writeText(questionsJson)
        if (!questionsEsJson.isNullOrBlank()) {
            File(dir, "questions_es.json").writeText(questionsEsJson)
        }
        if (!commentsText.isNullOrBlank()) {
            File(dir, "comments.json").writeText(commentsText)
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
        val localFile = importedQuestionsFile(entry.id)
        if (localFile.exists()) {
            return localFile.readText()
        }
        return context.assets.open(entry.questionsPath).bufferedReader().use { it.readText() }
    }

    private fun readSecondaryQuestionsJson(entry: ExamCatalogEntry): String? {
        val localFile = importedQuestionsEsFile(entry.id)
        if (localFile.exists()) {
            return localFile.readText()
        }
        val esPath = entry.questionsEsPath ?: return null
        return runCatching {
            context.assets.open(esPath).bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    fun cleanupMatchingLocalQuestions(entry: ExamCatalogEntry): Boolean {
        if (entry.isCustom) return false
        var changed = false
        val localEn = importedQuestionsFile(entry.id)
        if (localEn.exists() && entry.questionsPath.isNotBlank()) {
            val bundledEn = runCatching {
                context.assets.open(entry.questionsPath).bufferedReader().use { it.readText() }
            }.getOrNull()
            if (bundledEn != null && bundledEn.trim() == runCatching { localEn.readText().trim() }.getOrNull()) {
                localEn.delete()
                changed = true
            }
        }
        val localEs = importedQuestionsEsFile(entry.id)
        if (localEs.exists() && !entry.questionsEsPath.isNullOrBlank()) {
            val bundledEs = runCatching {
                context.assets.open(entry.questionsEsPath).bufferedReader().use { it.readText() }
            }.getOrNull()
            if (bundledEs != null && bundledEs.trim() == runCatching { localEs.readText().trim() }.getOrNull()) {
                localEs.delete()
                changed = true
            }
        }
        return changed
    }

    fun hasLocalQuestionsFile(examId: String): Boolean = importedQuestionsFile(examId).exists()

    fun hasLocalQuestionsEsFile(examId: String): Boolean = importedQuestionsEsFile(examId).exists()

    fun hasLocalCommentsFile(examId: String): Boolean = existingImportedCommentsFile(examId) != null

    fun readLocalCommentsRawText(examId: String): String? =
        existingImportedCommentsFile(examId)?.let { runCatching { it.readText() }.getOrNull() }

    suspend fun copyLocalCommentsIfPresent(fromExamId: String, toExamId: String) = withContext(Dispatchers.IO) {
        if (fromExamId == toExamId) return@withContext
        val src = existingImportedCommentsFile(fromExamId) ?: return@withContext
        val dstDir = examImportDir(toExamId).apply { mkdirs() }
        File(dstDir, "comments.json").writeText(src.readText())
    }

    fun readBundledCommentsRawText(entry: ExamCatalogEntry): String? {
        if (entry.isCustom) return null
        val candidatePaths = buildList {
            if (!entry.commentsPath.isNullOrBlank()) add(entry.commentsPath)
            if (entry.id == "ace") add("exams/ace/comments.json")
            if (entry.id == "ace") add("comments.json")
        }.distinct()
        for (assetPath in candidatePaths) {
            val text = runCatching {
                context.assets.open(assetPath).bufferedReader().use { it.readText() }
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                val parsed = runCatching { QuestionEvaluation.parseCommentsJson(text) }.getOrNull()
                if (parsed != null) return text
            }
        }
        return null
    }

    private fun readUriText(uri: Uri): String =
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")
}
