package com.example.data.remote

import android.content.Context
import android.util.Base64
import com.example.data.local.QuestionBankLoader
import com.example.model.ExamCatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class GitHubPrResult(
    val pullRequestUrl: String,
    val pullRequestNumber: Int,
    val branchName: String,
    val usedFork: Boolean,
)

data class ExamContributionFiles(
    val questionsJson: String,
    val questionsEsJson: String?,
    val commentsJson: String?,
)

class GitHubExamContributor(
    private val context: Context,
    private val loader: QuestionBankLoader = QuestionBankLoader(context),
) {
    suspend fun submitExamPullRequest(
        entry: ExamCatalogEntry,
        branchNameInput: String,
        githubToken: String,
        targetBaseBranch: String = "main",
        isCommentsOnly: Boolean = false,
        isNewExam: Boolean = false,
        includeQuestionsEn: Boolean? = null,
        includeQuestionsEs: Boolean? = null,
        includeComments: Boolean? = null,
    ): Result<GitHubPrResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanToken = githubToken.trim()
            require(cleanToken.isNotBlank()) {
                "Introduce tu token personal de GitHub para crear la rama y abrir la PR."
            }

            val files = readExamFiles(entry)
            val effectiveEn = (includeQuestionsEn ?: (files.questionsJson.isNotBlank())) &&
                files.questionsJson.isNotBlank()
            val effectiveEs = (includeQuestionsEs ?: !files.questionsEsJson.isNullOrBlank()) &&
                !files.questionsEsJson.isNullOrBlank()
            val effectiveComments = (includeComments ?: !files.commentsJson.isNullOrBlank()) &&
                !files.commentsJson.isNullOrBlank()

            require(effectiveEn || effectiveEs || effectiveComments) {
                "No hay archivos seleccionados para incluir en la Pull Request."
            }

            val desiredBranch = if (branchNameInput.isNotBlank()) {
                sanitizeBranchName(branchNameInput)
            } else if (isNewExam) {
                buildBranchName(entry.title.ifBlank { entry.id }, isCommentsOnly = false)
            } else {
                buildBranchName(
                    examTitleOrId = entry.title.ifBlank { entry.id },
                    includeQuestionsEn = effectiveEn,
                    includeQuestionsEs = effectiveEs,
                    includeComments = effectiveComments,
                )
            }

            // 1. Identify authenticated GitHub user
            val userObj = apiRequestJson("GET", "/user", cleanToken)
            val userLogin = userObj.optString("login").trim()
            require(userLogin.isNotBlank()) { "No se pudo verificar el usuario autenticado en GitHub." }

            // 2. Inspect target repository and permissions
            val repoObj = apiRequestJson("GET", "/repos/$FIXED_TARGET_REPO_SLUG", cleanToken)
            val permsObj = repoObj.optJSONObject("permissions")
            val hasPushAccess = permsObj?.optBoolean("push", false) == true
            val repoDefaultBranch = repoObj.optString("default_branch", "main").ifBlank { "main" }

            val baseBranch = resolveBaseBranch(FIXED_TARGET_REPO_SLUG, targetBaseBranch, repoDefaultBranch, cleanToken)
            val upstreamRef = apiRequestJson(
                "GET",
                "/repos/$FIXED_TARGET_REPO_SLUG/git/ref/heads/${encodeRefPath(baseBranch)}",
                cleanToken,
            )
            val baseCommitSha = upstreamRef.getJSONObject("object").getString("sha")
            val baseCommitObj = apiRequestJson(
                "GET",
                "/repos/$FIXED_TARGET_REPO_SLUG/git/commits/$baseCommitSha",
                cleanToken,
            )
            val baseTreeSha = baseCommitObj.getJSONObject("tree").getString("sha")

            // 3. Determine push repository (direct push vs automatic fork)
            var pushRepoSlug = FIXED_TARGET_REPO_SLUG
            var usedFork = false
            var pushBaseCommitSha = baseCommitSha
            var pushBaseTreeSha = baseTreeSha

            if (!hasPushAccess) {
                usedFork = true
                val forkObj = apiRequestJson(
                    "POST",
                    "/repos/$FIXED_TARGET_REPO_SLUG/forks",
                    cleanToken,
                    JSONObject().put("default_branch_only", true),
                )
                pushRepoSlug = forkObj.optString("full_name").ifBlank { "$userLogin/$FIXED_TARGET_REPO_NAME" }

                var forkRefReady = false
                var attempts = 0
                while (!forkRefReady && attempts < 10) {
                    attempts++
                    val refAttempt = runCatching {
                        apiRequestJson(
                            "GET",
                            "/repos/$pushRepoSlug/git/ref/heads/${encodeRefPath(baseBranch)}",
                            cleanToken,
                        )
                    }.getOrNull()
                    if (refAttempt != null) {
                        val forkSha = refAttempt.getJSONObject("object").getString("sha")
                        val forkCommit = apiRequestJson(
                            "GET",
                            "/repos/$pushRepoSlug/git/commits/$forkSha",
                            cleanToken,
                        )
                        pushBaseCommitSha = forkSha
                        pushBaseTreeSha = forkCommit.getJSONObject("tree").getString("sha")
                        forkRefReady = true
                    } else {
                        delay(1200L)
                    }
                }
                require(forkRefReady) {
                    "Tu fork se está inicializando en GitHub. Espera unos segundos y vuelve a intentarlo."
                }
            }

            // 4. Read latest upstream catalog.json files from targetBaseBranch
            val upstreamWebCatalog = fetchRepoFileTextOrNull(
                FIXED_TARGET_REPO_SLUG,
                "docs/exams/catalog.json",
                baseBranch,
                cleanToken,
            )
            val upstreamAndroidCatalog = fetchRepoFileTextOrNull(
                FIXED_TARGET_REPO_SLUG,
                "app/src/main/assets/exams/catalog.json",
                baseBranch,
                cleanToken,
            )

            val updatedWebCatalog = mergeCatalogJson(
                existingCatalogJson = upstreamWebCatalog,
                entry = entry,
                isWeb = true,
                includeEs = effectiveEs,
                includeComments = effectiveComments,
            )
            val updatedAndroidCatalog = mergeCatalogJson(
                existingCatalogJson = upstreamAndroidCatalog,
                entry = entry,
                isWeb = false,
                includeEs = effectiveEs,
                includeComments = effectiveComments,
            )

            // 5. Upload selected unique blobs and build atomic tree
            val treeArray = JSONArray().apply {
                if (effectiveEn) {
                    val questionsBlobSha = createBlob(pushRepoSlug, files.questionsJson, cleanToken)
                    put(treeBlob("docs/exams/${entry.id}/questions_en.json", questionsBlobSha))
                    put(treeBlob("app/src/main/assets/exams/${entry.id}/questions_en.json", questionsBlobSha))
                }
                if (effectiveEs) {
                    val questionsEsBlobSha = createBlob(pushRepoSlug, files.questionsEsJson!!, cleanToken)
                    put(treeBlob("docs/exams/${entry.id}/questions_es.json", questionsEsBlobSha))
                    put(treeBlob("app/src/main/assets/exams/${entry.id}/questions_es.json", questionsEsBlobSha))
                }
                if (effectiveComments) {
                    val commentsBlobSha = createBlob(pushRepoSlug, files.commentsJson!!, cleanToken)
                    put(treeBlob("docs/exams/${entry.id}/comments.json", commentsBlobSha))
                    put(treeBlob("app/src/main/assets/exams/${entry.id}/comments.json", commentsBlobSha))
                }

                if (upstreamWebCatalog != updatedWebCatalog) {
                    val webCatalogBlobSha = createBlob(pushRepoSlug, updatedWebCatalog, cleanToken)
                    put(treeBlob("docs/exams/catalog.json", webCatalogBlobSha))
                }
                if (upstreamAndroidCatalog != updatedAndroidCatalog) {
                    val androidCatalogBlobSha = createBlob(pushRepoSlug, updatedAndroidCatalog, cleanToken)
                    put(treeBlob("app/src/main/assets/exams/catalog.json", androidCatalogBlobSha))
                }
            }

            val treeObj = apiRequestJson(
                "POST",
                "/repos/$pushRepoSlug/git/trees",
                cleanToken,
                JSONObject()
                    .put("base_tree", pushBaseTreeSha)
                    .put("tree", treeArray),
            )
            val newTreeSha = treeObj.getString("sha")

            // 6. Create atomic commit
            val partsLabel = buildList {
                if (effectiveEn) add("EN")
                if (effectiveEs) add("ES")
                if (effectiveComments) add("comentarios")
            }.joinToString(" + ")

            val shortCodeUpper = entry.shortCode.ifBlank { entry.id.uppercase() }
            val commitMessage = if (isNewExam) {
                "feat(exam): añadir examen ${entry.title} ($shortCodeUpper)"
            } else {
                "feat(exam): actualizar $partsLabel en ${entry.title} ($shortCodeUpper)"
            }
            val commitObj = apiRequestJson(
                "POST",
                "/repos/$pushRepoSlug/git/commits",
                cleanToken,
                JSONObject()
                    .put("message", commitMessage)
                    .put("tree", newTreeSha)
                    .put("parents", JSONArray().put(pushBaseCommitSha)),
            )
            val newCommitSha = commitObj.getString("sha")

            // 7. Create branch ref (with automatic sequential suffix if it already exists)
            val finalBranch = createUniqueBranchRef(
                pushRepoSlug = pushRepoSlug,
                desiredBranch = desiredBranch,
                commitSha = newCommitSha,
                token = cleanToken,
                upstreamSlug = FIXED_TARGET_REPO_SLUG,
            )

            // 8. Open Pull Request into main
            val prHead = if (usedFork) "$userLogin:$finalBranch" else finalBranch
            val prTitle = if (isNewExam) {
                "Nuevo examen: ${entry.title} ($shortCodeUpper)"
            } else {
                "Actualización ($shortCodeUpper · $partsLabel): ${entry.title}"
            }
            val prBody = buildPrDescription(
                entry = entry,
                branchName = finalBranch,
                baseBranch = baseBranch,
                isNewExam = isNewExam,
                includeEn = effectiveEn,
                includeEs = effectiveEs,
                includeComments = effectiveComments,
            )
            val prObj = apiRequestJson(
                "POST",
                "/repos/$FIXED_TARGET_REPO_SLUG/pulls",
                cleanToken,
                JSONObject()
                    .put("title", prTitle)
                    .put("head", prHead)
                    .put("base", baseBranch)
                    .put("body", prBody),
            )

            GitHubPrResult(
                pullRequestUrl = prObj.getString("html_url"),
                pullRequestNumber = prObj.getInt("number"),
                branchName = finalBranch,
                usedFork = usedFork,
            )
        }
    }

    suspend fun exportPrBundleZip(
        entry: ExamCatalogEntry,
        branchNameInput: String,
        includeQuestionsEn: Boolean? = null,
        includeQuestionsEs: Boolean? = null,
        includeComments: Boolean? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val files = readExamFiles(entry)
            val effectiveEn = (includeQuestionsEn ?: files.questionsJson.isNotBlank()) &&
                files.questionsJson.isNotBlank()
            val effectiveEs = (includeQuestionsEs ?: !files.questionsEsJson.isNullOrBlank()) &&
                !files.questionsEsJson.isNullOrBlank()
            val effectiveComments = (includeComments ?: !files.commentsJson.isNullOrBlank()) &&
                !files.commentsJson.isNullOrBlank()

            val branchName = sanitizeBranchName(
                branchNameInput.ifBlank {
                    buildBranchName(
                        entry.title.ifBlank { entry.id },
                        includeQuestionsEn = effectiveEn,
                        includeQuestionsEs = effectiveEs,
                        includeComments = effectiveComments,
                    )
                }
            )

            val bundledCatalog = runCatching {
                context.assets.open("exams/catalog.json").bufferedReader().use { it.readText() }
            }.getOrNull()
            val mergedAndroidCatalog = mergeCatalogJson(
                bundledCatalog,
                entry,
                isWeb = false,
                includeEs = effectiveEs,
                includeComments = effectiveComments,
            )
            val mergedWebCatalog = mergeCatalogJson(
                bundledCatalog,
                entry,
                isWeb = true,
                includeEs = effectiveEs,
                includeComments = effectiveComments,
            )

            val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val zipFile = File(exportsDir, "${entry.id}_pr_bundle.zip")

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                fun putText(path: String, content: String) {
                    zos.putNextEntry(ZipEntry(path))
                    zos.write(content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }

                if (effectiveEn) {
                    putText("docs/exams/${entry.id}/questions_en.json", files.questionsJson)
                    putText("app/src/main/assets/exams/${entry.id}/questions_en.json", files.questionsJson)
                }
                if (effectiveEs) {
                    putText("docs/exams/${entry.id}/questions_es.json", files.questionsEsJson!!)
                    putText("app/src/main/assets/exams/${entry.id}/questions_es.json", files.questionsEsJson)
                }
                if (effectiveComments) {
                    putText("docs/exams/${entry.id}/comments.json", files.commentsJson!!)
                    putText("app/src/main/assets/exams/${entry.id}/comments.json", files.commentsJson)
                }

                putText("docs/exams/catalog.json", mergedWebCatalog)
                putText("app/src/main/assets/exams/catalog.json", mergedAndroidCatalog)
                putText(
                    "README_PR.md",
                    buildString {
                        appendLine("# Paquete para Pull Request: ${entry.title} (${entry.shortCode})")
                        appendLine()
                        appendLine("Rama sugerida: `$branchName` -> `main`")
                        appendLine()
                        appendLine("```bash")
                        appendLine("git checkout -b $branchName")
                        appendLine("# Copia las carpetas docs/ y app/ de este ZIP en la raíz del repositorio")
                        appendLine("git add docs/exams app/src/main/assets/exams")
                        appendLine("git commit -m \"feat(exam): actualizar ${entry.title}\"")
                        appendLine("git push -u origin $branchName")
                        appendLine("```")
                    },
                )
            }
            zipFile
        }
    }

    private fun readExamFiles(entry: ExamCatalogEntry): ExamContributionFiles {
        val localQuestions = loader.importedQuestionsFile(entry.id).takeIf { it.exists() }?.readText()
        val questionsJson = when {
            !localQuestions.isNullOrBlank() -> localQuestions
            entry.isCustom -> error("No se encontró questions.json para '${entry.title}'.")
            else -> context.assets.open(entry.questionsPath).bufferedReader().use { it.readText() }
        }

        val localQuestionsEs = loader.importedQuestionsEsFile(entry.id).takeIf { it.exists() }?.readText()
        val questionsEsJson = when {
            !localQuestionsEs.isNullOrBlank() -> localQuestionsEs
            !entry.isCustom && !entry.questionsEsPath.isNullOrBlank() ->
                runCatching { context.assets.open(entry.questionsEsPath).bufferedReader().use { it.readText() } }.getOrNull()
            else -> null
        }

        val commentsJson = run {
            val localJson = loader.importedCommentsFile(entry.id).takeIf { it.exists() }?.readText()
            if (!localJson.isNullOrBlank()) {
                localJson
            } else if (!entry.isCustom && !entry.commentsPath.isNullOrBlank()) {
                runCatching { context.assets.open(entry.commentsPath).bufferedReader().use { it.readText() } }.getOrNull()
            } else {
                null
            }
        }

        return ExamContributionFiles(
            questionsJson = questionsJson,
            questionsEsJson = questionsEsJson,
            commentsJson = commentsJson,
        )
    }

    private fun resolveBaseBranch(
        fullSlug: String,
        preferred: String,
        repoDefault: String,
        token: String,
    ): String {
        val hasPreferred = runCatching {
            apiRequestJson("GET", "/repos/$fullSlug/branches/${encodeRefPath(preferred)}", token)
        }.isSuccess
        return if (hasPreferred) preferred else repoDefault
    }

    private fun fetchRepoFileTextOrNull(
        fullSlug: String,
        path: String,
        ref: String,
        token: String,
    ): String? {
        return runCatching {
            val obj = apiRequestJson(
                "GET",
                "/repos/$fullSlug/contents/$path?ref=${urlEncode(ref)}",
                token,
            )
            val encoded = obj.optString("content").replace("\n", "").replace("\r", "")
            if (encoded.isBlank()) null else String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun createBlob(fullSlug: String, text: String, token: String): String {
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val obj = apiRequestJson(
            "POST",
            "/repos/$fullSlug/git/blobs",
            token,
            JSONObject()
                .put("content", b64)
                .put("encoding", "base64"),
        )
        return obj.getString("sha")
    }

    private fun fetchMatchingBranchNames(
        fullSlug: String,
        desiredBranch: String,
        token: String,
    ): MutableSet<String> {
        val found = mutableSetOf<String>()
        runCatching {
            val rawText = apiRequestRaw(
                "GET",
                "/repos/$fullSlug/git/matching-refs/heads/${encodeRefPath(desiredBranch)}",
                token,
            ).trim()
            if (rawText.startsWith("[")) {
                val arr = JSONArray(rawText)
                for (i in 0 until arr.length()) {
                    val ref = arr.optJSONObject(i)?.optString("ref").orEmpty()
                    if (ref.startsWith("refs/heads/")) {
                        found.add(ref.removePrefix("refs/heads/"))
                    }
                }
            } else if (rawText.startsWith("{")) {
                val ref = JSONObject(rawText).optString("ref")
                if (ref.startsWith("refs/heads/")) {
                    found.add(ref.removePrefix("refs/heads/"))
                }
            }
        }
        return found
    }

    private fun doesExactBranchExist(
        fullSlug: String,
        candidate: String,
        token: String,
    ): Boolean = runCatching {
        apiRequestJson("GET", "/repos/$fullSlug/branches/${encodeRefPath(candidate)}", token)
    }.isSuccess

    private fun createUniqueBranchRef(
        pushRepoSlug: String,
        desiredBranch: String,
        commitSha: String,
        token: String,
        upstreamSlug: String = FIXED_TARGET_REPO_SLUG,
    ): String {
        val existingSet = fetchMatchingBranchNames(pushRepoSlug, desiredBranch, token)
        if (upstreamSlug != pushRepoSlug) {
            existingSet.addAll(fetchMatchingBranchNames(upstreamSlug, desiredBranch, token))
        }

        var candidate = resolveNextSequentialBranch(desiredBranch, existingSet)
        for (attempt in 2..30) {
            val existsInPush = doesExactBranchExist(pushRepoSlug, candidate, token)
            val existsInUpstream = !existsInPush &&
                upstreamSlug != pushRepoSlug &&
                doesExactBranchExist(upstreamSlug, candidate, token)
            if (!existsInPush && !existsInUpstream) {
                apiRequestJson(
                    "POST",
                    "/repos/$pushRepoSlug/git/refs",
                    token,
                    JSONObject()
                        .put("ref", "refs/heads/$candidate")
                        .put("sha", commitSha),
                )
                return candidate
            }
            existingSet.add(candidate)
            candidate = resolveNextSequentialBranch(desiredBranch, existingSet)
        }
        val fallback = appendSequentialBranchSuffix(
            sanitizeBranchName(desiredBranch),
            (System.currentTimeMillis() % 100_000L).toInt(),
        )
        apiRequestJson(
            "POST",
            "/repos/$pushRepoSlug/git/refs",
            token,
            JSONObject()
                .put("ref", "refs/heads/$fallback")
                .put("sha", commitSha),
        )
        return fallback
    }

    private fun treeBlob(path: String, sha: String): JSONObject =
        JSONObject()
            .put("path", path)
            .put("mode", "100644")
            .put("type", "blob")
            .put("sha", sha)

    private fun buildPrDescription(
        entry: ExamCatalogEntry,
        branchName: String,
        baseBranch: String,
        isNewExam: Boolean,
        includeEn: Boolean,
        includeEs: Boolean,
        includeComments: Boolean,
    ): String = buildString {
        appendLine(
            if (isNewExam) {
                "## Nuevo examen comunitario pendiente de validación"
            } else {
                "## Actualización comunitaria pendiente de validación"
            }
        )
        appendLine()
        appendLine("- **ID:** `${entry.id}`")
        appendLine("- **Siglas:** `${entry.shortCode.ifBlank { entry.id.uppercase() }}`")
        appendLine("- **Título:** ${entry.title}")
        appendLine("- **Proveedor:** ${entry.provider.ifBlank { "Comunidad" }}")
        appendLine("- **Rama:** `$branchName` -> `$baseBranch`")
        appendLine("- **Preguntas EN:** ${if (includeEn) "Actualizadas (`questions_en.json`)" else "Sin cambios"}")
        appendLine("- **Preguntas ES:** ${if (includeEs) "Actualizadas (`questions_es.json`)" else "Sin cambios"}")
        appendLine("- **Comentarios:** ${if (includeComments) "Actualizados (`comments.json`)" else "Sin cambios"}")
        appendLine()
        appendLine(
            "Al aprobar y hacer merge de esta PR en `$baseBranch`, los cambios quedarán disponibles automáticamente para todos en GitHub Pages y en la próxima compilación de Android."
        )
    }

    private fun apiRequestJson(
        method: String,
        endpoint: String,
        token: String,
        body: JSONObject? = null,
    ): JSONObject {
        val responseText = apiRequestRaw(method, endpoint, token, body)
        return if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
    }

    private fun apiRequestRaw(
        method: String,
        endpoint: String,
        token: String,
        body: JSONObject? = null,
    ): String {
        val url = URL("https://api.github.com$endpoint")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "ExamPrep-Android")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { os ->
                    os.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            if (code !in 200..299) {
                val errMsg = runCatching { JSONObject(responseText).optString("message") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "HTTP $code en GitHub API"
                throw IllegalStateException(errMsg)
            }
            return responseText
        } finally {
            conn.disconnect()
        }
    }

    private fun encodeRefPath(branchName: String): String =
        branchName.split("/").joinToString("/") { urlEncode(it) }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val FIXED_TARGET_REPO_SLUG = "davidmaro28/gcp-exam"
        private const val FIXED_TARGET_REPO_NAME = "gcp-exam"

        private val DIACRITICS_REGEX = Regex("""\p{Mn}+""")
        private val NON_BRANCH_CHARS = Regex("""[^a-z0-9-]+""")
        private val MULTI_DASH = Regex("""-{2,}""")

        private val KNOWN_BRANCH_PREFIXES = listOf(
            "eng-asks&comments",
            "spa-asks&comments",
            "comments",
            "asks",
            "eng-asks",
            "spa-asks",
        )

        private fun sanitizeBranchSlug(raw: String, fallback: String = "nuevo-examen"): String {
            val normalized = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
                .replace(DIACRITICS_REGEX, "")
                .lowercase()
                .replace(Regex("""[\s._/]+"""), "-")
                .replace(NON_BRANCH_CHARS, "-")
                .replace(MULTI_DASH, "-")
                .trim('-')
                .take(50)
                .trimEnd('-')
            return normalized.ifBlank { fallback }
        }

        fun sanitizeBranchName(raw: String): String {
            val trimmed = raw.trim()
            val lower = trimmed.lowercase()
            for (prefix in KNOWN_BRANCH_PREFIXES) {
                if (lower.startsWith("$prefix/")) {
                    val rest = trimmed.substring(prefix.length + 1)
                    return "$prefix/${sanitizeBranchSlug(rest, "examen")}"
                }
            }
            return sanitizeBranchSlug(trimmed, "nuevo-examen")
        }

        fun resolveUpdateBranchPrefix(
            includeQuestionsEn: Boolean,
            includeQuestionsEs: Boolean,
            includeComments: Boolean,
        ): String = when {
            includeQuestionsEn && includeQuestionsEs && includeComments -> ""
            !includeQuestionsEn && !includeQuestionsEs && includeComments -> "comments"
            includeQuestionsEn && includeQuestionsEs && !includeComments -> "asks"
            includeQuestionsEn && !includeQuestionsEs && !includeComments -> "eng-asks"
            !includeQuestionsEn && includeQuestionsEs && !includeComments -> "spa-asks"
            includeQuestionsEn && !includeQuestionsEs && includeComments -> "eng-asks&comments"
            !includeQuestionsEn && includeQuestionsEs && includeComments -> "spa-asks&comments"
            else -> "comments"
        }

        fun buildBranchName(
            examTitleOrId: String,
            isCommentsOnly: Boolean = false,
            includeQuestionsEn: Boolean? = null,
            includeQuestionsEs: Boolean? = null,
            includeComments: Boolean? = null,
        ): String {
            if (includeQuestionsEn != null || includeQuestionsEs != null || includeComments != null) {
                val prefix = resolveUpdateBranchPrefix(
                    includeQuestionsEn = includeQuestionsEn == true,
                    includeQuestionsEs = includeQuestionsEs == true,
                    includeComments = includeComments == true,
                )
                val slug = sanitizeBranchSlug(
                    examTitleOrId,
                    if (prefix.isNotEmpty()) "examen" else "nuevo-examen",
                )
                return if (prefix.isNotEmpty()) "$prefix/$slug" else slug
            }
            val slug = sanitizeBranchSlug(
                examTitleOrId,
                if (isCommentsOnly) "examen" else "nuevo-examen",
            )
            return if (isCommentsOnly) "comments/$slug" else slug
        }

        fun appendSequentialBranchSuffix(baseBranch: String, sequenceNumber: Int): String {
            if (sequenceNumber <= 1) return baseBranch
            val suffix = "-$sequenceNumber"
            val slashIdx = baseBranch.indexOf('/')
            return if (slashIdx > 0) {
                val prefix = baseBranch.substring(0, slashIdx)
                val slug = baseBranch.substring(slashIdx + 1).take(48).trimEnd('-').ifBlank { "examen" }
                "$prefix/$slug$suffix"
            } else {
                val slug = baseBranch.take(48).trimEnd('-').ifBlank { "nuevo-examen" }
                "$slug$suffix"
            }
        }

        fun resolveNextSequentialBranch(desiredBranch: String, existingBranches: Collection<String>): String {
            val cleanDesired = sanitizeBranchName(desiredBranch)
            val existingLower = existingBranches.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            if (cleanDesired.lowercase() !in existingLower) {
                return cleanDesired
            }
            var seq = 2
            while (seq <= 999) {
                val candidate = appendSequentialBranchSuffix(cleanDesired, seq)
                if (candidate.lowercase() !in existingLower) {
                    return candidate
                }
                seq++
            }
            return appendSequentialBranchSuffix(
                cleanDesired,
                (System.currentTimeMillis() % 100_000L).toInt(),
            )
        }

        fun mergeCatalogJson(
            existingCatalogJson: String?,
            entry: ExamCatalogEntry,
            isWeb: Boolean,
            includeEs: Boolean = false,
            includeComments: Boolean = false,
        ): String {
            val array = runCatching {
                val trimmed = existingCatalogJson?.trim().orEmpty()
                if (trimmed.isBlank()) JSONArray() else JSONArray(trimmed)
            }.getOrDefault(JSONArray())

            var existingObj: JSONObject? = null
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.optString("id") == entry.id) {
                    existingObj = obj
                    break
                }
            }

            val prefix = if (isWeb) "./exams/${entry.id}" else "exams/${entry.id}"
            val existingHasEs = existingObj != null && (
                (!existingObj.isNull("questionsEsPath") && existingObj.optString("questionsEsPath").isNotBlank()) ||
                    (!existingObj.isNull("secondaryLanguage") && existingObj.optString("secondaryLanguage").isNotBlank())
                )
            val existingHasComments = existingObj != null &&
                !existingObj.isNull("commentsPath") &&
                existingObj.optString("commentsPath").isNotBlank()

            val hasEs = includeEs || existingHasEs || !entry.questionsEsPath.isNullOrBlank() || !entry.secondaryLanguage.isNullOrBlank()
            val hasComments = includeComments || existingHasComments || !entry.commentsPath.isNullOrBlank() || entry.hasImportedCommentsOverride

            val newItem = JSONObject().apply {
                put("id", entry.id)
                put("shortCode", entry.shortCode.ifBlank { existingObj?.optString("shortCode").orEmpty().ifBlank { entry.id.uppercase() } })
                put("title", entry.title.ifBlank { existingObj?.optString("title").orEmpty().ifBlank { entry.id } })
                put("provider", entry.provider.ifBlank { existingObj?.optString("provider").orEmpty().ifBlank { "Comunidad" } })
                put("description", entry.description.ifBlank { existingObj?.optString("description").orEmpty() })
                put("primaryLanguage", entry.primaryLanguage.ifBlank { existingObj?.optString("primaryLanguage").orEmpty().ifBlank { "EN" } })
                if (hasEs) {
                    put("secondaryLanguage", entry.secondaryLanguage ?: existingObj?.optString("secondaryLanguage")?.takeIf { it.isNotBlank() } ?: "ES")
                } else {
                    put("secondaryLanguage", JSONObject.NULL)
                }
                put("questionsPath", "$prefix/questions_en.json")
                if (hasEs) {
                    put("questionsEsPath", "$prefix/questions_es.json")
                } else {
                    put("questionsEsPath", JSONObject.NULL)
                }
                if (hasComments) {
                    put("commentsPath", "$prefix/comments.json")
                } else {
                    put("commentsPath", JSONObject.NULL)
                }
            }

            val resultArray = JSONArray()
            var replaced = false
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.optString("id") == entry.id) {
                    resultArray.put(newItem)
                    replaced = true
                } else {
                    resultArray.put(obj)
                }
            }
            if (!replaced) {
                resultArray.put(newItem)
            }
            return resultArray.toString(2) + "\n"
        }
    }
}
