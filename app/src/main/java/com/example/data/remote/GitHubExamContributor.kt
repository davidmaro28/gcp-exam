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
    val targetRepo: String,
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
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSavedRepoSlug(): String =
        prefs.getString(PREF_REPO_SLUG, DEFAULT_REPO_HINT).orEmpty().ifBlank { DEFAULT_REPO_HINT }

    fun saveRepoSlug(repoSlug: String) {
        prefs.edit().putString(PREF_REPO_SLUG, repoSlug.trim()).apply()
    }

    suspend fun submitExamPullRequest(
        entry: ExamCatalogEntry,
        repoSlugInput: String,
        branchNameInput: String,
        githubToken: String,
        targetBaseBranch: String = "main",
    ): Result<GitHubPrResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRepo = parseRepoSlug(repoSlugInput)
            val cleanToken = githubToken.trim()
            require(cleanToken.isNotBlank()) {
                "Introduce tu token personal de GitHub para crear la rama y abrir la PR."
            }

            saveRepoSlug(cleanRepo.fullSlug)
            val files = readExamFiles(entry)
            val desiredBranch = sanitizeBranchName(branchNameInput.ifBlank { entry.title.ifBlank { entry.id } })

            // 1. Identify authenticated GitHub user
            val userObj = apiRequestJson("GET", "/user", cleanToken)
            val userLogin = userObj.optString("login").trim()
            require(userLogin.isNotBlank()) { "No se pudo verificar el usuario autenticado en GitHub." }

            // 2. Inspect target repository and permissions
            val repoObj = apiRequestJson("GET", "/repos/${cleanRepo.fullSlug}", cleanToken)
            val permsObj = repoObj.optJSONObject("permissions")
            val hasPushAccess = permsObj?.optBoolean("push", false) == true
            val repoDefaultBranch = repoObj.optString("default_branch", "main").ifBlank { "main" }

            val baseBranch = resolveBaseBranch(cleanRepo.fullSlug, targetBaseBranch, repoDefaultBranch, cleanToken)
            val upstreamRef = apiRequestJson(
                "GET",
                "/repos/${cleanRepo.fullSlug}/git/ref/heads/${urlEncode(baseBranch)}",
                cleanToken,
            )
            val baseCommitSha = upstreamRef.getJSONObject("object").getString("sha")
            val baseCommitObj = apiRequestJson(
                "GET",
                "/repos/${cleanRepo.fullSlug}/git/commits/$baseCommitSha",
                cleanToken,
            )
            val baseTreeSha = baseCommitObj.getJSONObject("tree").getString("sha")

            // 3. Determine push repository (direct push vs automatic fork)
            var pushRepoSlug = cleanRepo.fullSlug
            var usedFork = false
            var pushBaseCommitSha = baseCommitSha
            var pushBaseTreeSha = baseTreeSha

            if (!hasPushAccess) {
                usedFork = true
                val forkObj = apiRequestJson(
                    "POST",
                    "/repos/${cleanRepo.fullSlug}/forks",
                    cleanToken,
                    JSONObject().put("default_branch_only", true),
                )
                pushRepoSlug = forkObj.optString("full_name").ifBlank { "$userLogin/${cleanRepo.repo}" }

                // Poll briefly until GitHub finishes initializing the fork's git refs
                var forkRefReady = false
                var attempts = 0
                while (!forkRefReady && attempts < 10) {
                    attempts++
                    val refAttempt = runCatching {
                        apiRequestJson(
                            "GET",
                            "/repos/$pushRepoSlug/git/ref/heads/${urlEncode(baseBranch)}",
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
                cleanRepo.fullSlug,
                "docs/exams/catalog.json",
                baseBranch,
                cleanToken,
            )
            val upstreamAndroidCatalog = fetchRepoFileTextOrNull(
                cleanRepo.fullSlug,
                "app/src/main/assets/exams/catalog.json",
                baseBranch,
                cleanToken,
            )

            val updatedWebCatalog = mergeCatalogJson(upstreamWebCatalog, entry, isWeb = true)
            val updatedAndroidCatalog = mergeCatalogJson(upstreamAndroidCatalog, entry, isWeb = false)

            // 5. Upload unique blobs once (shared between docs/ and app/src/main/assets/)
            val questionsBlobSha = createBlob(pushRepoSlug, files.questionsJson, cleanToken)
            val questionsEsBlobSha = files.questionsEsJson?.let { createBlob(pushRepoSlug, it, cleanToken) }
            val commentsBlobSha = files.commentsJson?.let { createBlob(pushRepoSlug, it, cleanToken) }
            val webCatalogBlobSha = createBlob(pushRepoSlug, updatedWebCatalog, cleanToken)
            val androidCatalogBlobSha = createBlob(pushRepoSlug, updatedAndroidCatalog, cleanToken)

            // 6. Build atomic tree with both GitHub Pages (docs/) and Android assets
            val treeArray = JSONArray().apply {
                put(treeBlob("docs/exams/${entry.id}/questions_en.json", questionsBlobSha))
                put(treeBlob("app/src/main/assets/exams/${entry.id}/questions_en.json", questionsBlobSha))

                if (questionsEsBlobSha != null) {
                    put(treeBlob("docs/exams/${entry.id}/questions_es.json", questionsEsBlobSha))
                    put(treeBlob("app/src/main/assets/exams/${entry.id}/questions_es.json", questionsEsBlobSha))
                }
                if (commentsBlobSha != null) {
                    put(treeBlob("docs/exams/${entry.id}/comments.json", commentsBlobSha))
                    put(treeBlob("app/src/main/assets/exams/${entry.id}/comments.json", commentsBlobSha))
                }

                put(treeBlob("docs/exams/catalog.json", webCatalogBlobSha))
                put(treeBlob("app/src/main/assets/exams/catalog.json", androidCatalogBlobSha))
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

            // 7. Create atomic commit
            val commitObj = apiRequestJson(
                "POST",
                "/repos/$pushRepoSlug/git/commits",
                cleanToken,
                JSONObject()
                    .put("message", "feat(exam): añadir examen ${entry.title} (${entry.shortCode})")
                    .put("tree", newTreeSha)
                    .put("parents", JSONArray().put(pushBaseCommitSha)),
            )
            val newCommitSha = commitObj.getString("sha")

            // 8. Create branch ref named after the exam (with conflict-safe suffix if needed)
            val finalBranch = createUniqueBranchRef(pushRepoSlug, desiredBranch, newCommitSha, cleanToken)

            // 9. Open Pull Request into main
            val prHead = if (usedFork) "$userLogin:$finalBranch" else finalBranch
            val prBody = buildPrDescription(entry, files, finalBranch)
            val prObj = apiRequestJson(
                "POST",
                "/repos/${cleanRepo.fullSlug}/pulls",
                cleanToken,
                JSONObject()
                    .put("title", "Nuevo examen: ${entry.title} (${entry.shortCode})")
                    .put("head", prHead)
                    .put("base", baseBranch)
                    .put("body", prBody),
            )

            GitHubPrResult(
                pullRequestUrl = prObj.getString("html_url"),
                pullRequestNumber = prObj.getInt("number"),
                branchName = finalBranch,
                targetRepo = cleanRepo.fullSlug,
                usedFork = usedFork,
            )
        }
    }

    suspend fun exportPrBundleZip(
        entry: ExamCatalogEntry,
        branchNameInput: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val files = readExamFiles(entry)
            val branchName = sanitizeBranchName(branchNameInput.ifBlank { entry.title.ifBlank { entry.id } })

            val bundledCatalog = runCatching {
                context.assets.open("exams/catalog.json").bufferedReader().use { it.readText() }
            }.getOrNull()
            val mergedAndroidCatalog = mergeCatalogJson(bundledCatalog, entry, isWeb = false)
            val mergedWebCatalog = mergeCatalogJson(bundledCatalog, entry, isWeb = true)

            val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val zipFile = File(exportsDir, "${entry.id}_pr_bundle.zip")

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                fun putText(path: String, content: String) {
                    zos.putNextEntry(ZipEntry(path))
                    zos.write(content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }

                putText("docs/exams/${entry.id}/questions_en.json", files.questionsJson)
                putText("app/src/main/assets/exams/${entry.id}/questions_en.json", files.questionsJson)

                if (!files.questionsEsJson.isNullOrBlank()) {
                    putText("docs/exams/${entry.id}/questions_es.json", files.questionsEsJson)
                    putText("app/src/main/assets/exams/${entry.id}/questions_es.json", files.questionsEsJson)
                }
                if (!files.commentsJson.isNullOrBlank()) {
                    putText("docs/exams/${entry.id}/comments.json", files.commentsJson)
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
                        appendLine("git commit -m \"feat(exam): añadir examen ${entry.title}\"")
                        appendLine("git push -u origin $branchName")
                        appendLine("```")
                    },
                )
            }
            zipFile
        }
    }

    private fun readExamFiles(entry: ExamCatalogEntry): ExamContributionFiles {
        val questionsJson = if (entry.isCustom) {
            val file = loader.importedQuestionsFile(entry.id)
            require(file.exists()) { "No se encontró questions.json para '${entry.title}'." }
            file.readText()
        } else {
            context.assets.open(entry.questionsPath).bufferedReader().use { it.readText() }
        }

        val questionsEsJson = if (entry.isCustom) {
            loader.importedQuestionsEsFile(entry.id).takeIf { it.exists() }?.readText()
        } else {
            entry.questionsEsPath?.let { path ->
                runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
            }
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
            apiRequestJson("GET", "/repos/$fullSlug/git/ref/heads/${urlEncode(preferred)}", token)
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

    private fun createUniqueBranchRef(
        fullSlug: String,
        desiredBranch: String,
        commitSha: String,
        token: String,
    ): String {
        var candidate = desiredBranch
        for (attempt in 1..6) {
            val exists = runCatching {
                apiRequestJson("GET", "/repos/$fullSlug/git/ref/heads/${urlEncode(candidate)}", token)
            }.isSuccess
            if (!exists) {
                apiRequestJson(
                    "POST",
                    "/repos/$fullSlug/git/refs",
                    token,
                    JSONObject()
                        .put("ref", "refs/heads/$candidate")
                        .put("sha", commitSha),
                )
                return candidate
            }
            candidate = "${desiredBranch.take(36)}-${attempt + 1}"
        }
        val fallback = "${desiredBranch.take(30)}-${System.currentTimeMillis().toString().takeLast(5)}"
        apiRequestJson(
            "POST",
            "/repos/$fullSlug/git/refs",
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
        files: ExamContributionFiles,
        branchName: String,
    ): String = buildString {
        appendLine("## Nuevo examen comunitario pendiente de validación")
        appendLine()
        appendLine("- **ID:** `${entry.id}`")
        appendLine("- **Siglas:** `${entry.shortCode}`")
        appendLine("- **Título:** ${entry.title}")
        appendLine("- **Proveedor:** ${entry.provider}")
        appendLine("- **Rama:** `$branchName` -> `main`")
        appendLine("- **Traducción ES:** ${if (!files.questionsEsJson.isNullOrBlank()) "Sí (`questions_es.json`)" else "No"}")
        appendLine("- **Comentarios:** ${if (!files.commentsJson.isNullOrBlank()) "Sí (`comments.json`)" else "No"}")
        appendLine()
        appendLine("Al aprobar y hacer merge de esta PR en `main`, el examen quedará disponible automáticamente para todos en GitHub Pages y en la próxima compilación de Android.")
    }

    private fun apiRequestJson(
        method: String,
        endpoint: String,
        token: String,
        body: JSONObject? = null,
    ): JSONObject {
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
            return if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
        } finally {
            conn.disconnect()
        }
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val PREFS_NAME = "exam_prep_github_prefs"
        private const val PREF_REPO_SLUG = "target_repo_slug"
        const val DEFAULT_REPO_HINT = "davidmaro28/"

        private val REPO_REGEX = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")
        private val DIACRITICS_REGEX = Regex("""\p{Mn}+""")
        private val NON_BRANCH_CHARS = Regex("""[^a-z0-9_-]+""")
        private val MULTI_DASH = Regex("""-{2,}""")

        fun parseRepoSlug(raw: String): RepoSlug {
            val cleaned = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removeSuffix(".git")
                .trim('/')
            require(REPO_REGEX.matches(cleaned)) {
                "Escribe el repositorio destino con formato 'usuario/repositorio' (ej. davidmaro28/mi-repo)."
            }
            val parts = cleaned.split("/", limit = 2)
            return RepoSlug(owner = parts[0], repo = parts[1])
        }

        fun sanitizeBranchName(raw: String): String {
            val normalized = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
                .replace(DIACRITICS_REGEX, "")
                .lowercase()
                .replace(Regex("""[\s./]+"""), "-")
                .replace(NON_BRANCH_CHARS, "-")
                .replace(MULTI_DASH, "-")
                .trim('-', '_')
                .take(45)
            return normalized.ifBlank { "nuevo-examen" }
        }

        fun mergeCatalogJson(
            existingCatalogJson: String?,
            entry: ExamCatalogEntry,
            isWeb: Boolean,
        ): String {
            val array = runCatching {
                val trimmed = existingCatalogJson?.trim().orEmpty()
                if (trimmed.isBlank()) JSONArray() else JSONArray(trimmed)
            }.getOrDefault(JSONArray())

            val prefix = if (isWeb) "./exams/${entry.id}" else "exams/${entry.id}"
            val hasEs = !entry.questionsEsPath.isNullOrBlank() || !entry.secondaryLanguage.isNullOrBlank()
            val hasComments = !entry.commentsPath.isNullOrBlank() || entry.hasImportedCommentsOverride

            val newItem = JSONObject().apply {
                put("id", entry.id)
                put("shortCode", entry.shortCode.ifBlank { entry.id.uppercase() })
                put("title", entry.title)
                put("provider", entry.provider.ifBlank { "Comunidad" })
                put("description", entry.description)
                put("primaryLanguage", entry.primaryLanguage.ifBlank { "EN" })
                if (hasEs) {
                    put("secondaryLanguage", entry.secondaryLanguage ?: "ES")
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

data class RepoSlug(val owner: String, val repo: String) {
    val fullSlug: String get() = "$owner/$repo"
}
