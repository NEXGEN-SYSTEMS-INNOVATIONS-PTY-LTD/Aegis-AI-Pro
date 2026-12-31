package com.example.engine

import com.example.data.AegisFirestoreRepository
import com.example.data.StarterFileSeed
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class GitHubImportSummary(
    val repoSlug: String,
    val branch: String,
    val importedFiles: List<StarterFileSeed>
)

data class GitHubKnowledgeImportSummary(
    val repoSlug: String,
    val branch: String,
    val entries: List<StarterFileSeed>
)

class GitHubRepoImporter {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    private val supportedExtensions = listOf(
        ".py", ".ts", ".tsx", ".js", ".kt", ".kts", ".rs", ".go", ".json", ".toml", ".md"
    )

    private val ignoredDirectories = listOf(
        "node_modules/", ".git/", "dist/", "build/", ".gradle/", "vendor/", "__pycache__/", ".venv/"
    )

    /**
     * Parses `owner/repo` or `https://github.com/owner/repo` into clean `owner/repo`.
     */
    fun parseOwnerRepo(rawInput: String): String {
        val trimmed = rawInput.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removeSuffix(".git")
            .trim('/')
        val parts = trimmed.split('/').filter { it.isNotBlank() }
        require(parts.size >= 2) {
            "Enter a valid GitHub repository in 'owner/repo' format (e.g., 'pallets/click')."
        }
        val slug = "${parts[0]}/${parts[1]}"
        require(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(slug)) {
            "Invalid characters in repository slug '$slug'."
        }
        return slug
    }

    suspend fun fetchPublicRepositoryFiles(
        rawRepoInput: String,
        subpathFilter: String = "",
        optionalGithubToken: String = "",
        maxFiles: Int = 12
    ): Result<GitHubImportSummary> = withContext(Dispatchers.IO) {
        try {
            val slug = parseOwnerRepo(rawRepoInput)
            val cleanSubpath = subpathFilter.trim().trim('/')

            // 1. Resolve default branch from GitHub Repo metadata API
            val repoMetaReq = Request.Builder()
                .url("https://api.github.com/repos/$slug")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AegisAgent-Android/1.0")
                .apply {
                    if (optionalGithubToken.isNotBlank()) {
                        header("Authorization", "Bearer ${optionalGithubToken.trim()}")
                    }
                }
                .build()

            val defaultBranch = httpClient.newCall(repoMetaReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException(
                        "GitHub API returned HTTP ${resp.code} for '$slug'. Verify the repository exists and is public (or configure a GitHub token in System)."
                    )
                }
                val body = resp.body?.string().orEmpty()
                JSONObject(body).optString("default_branch", "main").ifBlank { "main" }
            }

            // 2. Fetch recursive git tree for default branch
            val treeReq = Request.Builder()
                .url("https://api.github.com/repos/$slug/git/trees/$defaultBranch?recursive=1")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AegisAgent-Android/1.0")
                .apply {
                    if (optionalGithubToken.isNotBlank()) {
                        header("Authorization", "Bearer ${optionalGithubToken.trim()}")
                    }
                }
                .build()

            val candidatePaths = mutableListOf<String>()
            httpClient.newCall(treeReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Failed to fetch repository tree (HTTP ${resp.code}).")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val treeArr = json.optJSONArray("tree")
                if (treeArr != null) {
                    for (i in 0 until treeArr.length()) {
                        val node = treeArr.getJSONObject(i)
                        if (node.optString("type") != "blob") continue
                        val path = node.optString("path", "")
                        val size = node.optInt("size", 0)
                        if (path.isBlank() || size <= 0 || size > 65_000) continue
                        if (ignoredDirectories.any { path.startsWith(it) || path.contains("/$it") }) continue
                        if (cleanSubpath.isNotBlank() && !path.startsWith(cleanSubpath)) continue
                        val lower = path.lowercase()
                        if (supportedExtensions.any { lower.endsWith(it) }) {
                            candidatePaths.add(path)
                        }
                    }

                    suspend fun fetchKnowledgeFiles(
                        rawRepoInput: String,
                        subpathFilter: String = "",
                        optionalGithubToken: String = "",
                        maxFiles: Int = 20
                    ): Result<GitHubKnowledgeImportSummary> = withContext(Dispatchers.IO) {
                        try {
                            val slug = parseOwnerRepo(rawRepoInput)
                            val cleanSubpath = subpathFilter.trim().trim('/')
                            require(cleanSubpath.isEmpty() || !cleanSubpath.contains("..")) {
                                "Knowledge import path cannot contain '..'."
                            }
                            val headers = Request.Builder()
                                .header("Accept", "application/vnd.github+json")
                                .header("User-Agent", "AegisAgent-Android/1.0")
                                .apply {
                                    if (optionalGithubToken.isNotBlank()) {
                                        header("Authorization", "Bearer ${optionalGithubToken.trim()}")
                                    }
                                }

                            val repositoryRequest = headers
                                .url("https://api.github.com/repos/$slug")
                                .get()
                                .build()
                            val branch = httpClient.newCall(repositoryRequest).execute().use { response ->
                                if (!response.isSuccessful) {
                                    throw IllegalStateException("GitHub repository lookup failed (HTTP ${response.code}) for '$slug'.")
                                }
                                JSONObject(response.body?.string().orEmpty())
                                    .optString("default_branch")
                                    .ifBlank { "main" }
                            }

                            val treeRequest = headers
                                .url("https://api.github.com/repos/$slug/git/trees/$branch?recursive=1")
                                .get()
                                .build()
                            val candidates = mutableListOf<Pair<String, Int>>()
                            httpClient.newCall(treeRequest).execute().use { response ->
                                if (!response.isSuccessful) {
                                    throw IllegalStateException("GitHub repository tree fetch failed (HTTP ${response.code}).")
                                }
                                val tree = JSONObject(response.body?.string().orEmpty()).optJSONArray("tree")
                                if (tree != null) {
                                    for (index in 0 until tree.length()) {
                                        val item = tree.optJSONObject(index) ?: continue
                                        val path = item.optString("path")
                                        val size = item.optInt("size")
                                        val lower = path.lowercase()
                                        val isKnowledge = lower.endsWith(".md") &&
                                            (cleanSubpath.isNotBlank() ||
                                                lower == "readme.md" ||
                                                lower.startsWith("docs/") ||
                                                lower.startsWith("knowledge/") ||
                                                lower.startsWith("skills/") ||
                                                lower.startsWith(".aegis/skills/"))
                                        val pathMatches = cleanSubpath.isBlank() ||
                                            path == cleanSubpath ||
                                            path.startsWith("$cleanSubpath/")
                                        if (item.optString("type") == "blob" &&
                                            size in 1..65_000 &&
                                            isKnowledge &&
                                            pathMatches &&
                                            ignoredDirectories.none { path.startsWith(it) || path.contains("/$it") }
                                        ) {
                                            candidates.add(path to size)
                                        }
                                    }
                                }
                            }
                            if (candidates.isEmpty()) {
                                throw IllegalStateException(
                                    "No Markdown knowledge files found in README.md, docs/, knowledge/, skills/, or .aegis/skills/ in '$slug'."
                                )
                            }

                            val entries = mutableListOf<StarterFileSeed>()
                            for ((path, _) in candidates.sortedBy { it.first }.take(maxFiles.coerceIn(1, 40))) {
                                val safePath = AegisFirestoreRepository.normalizeSafePath(path)
                                val contentRequest = Request.Builder()
                                    .url("https://raw.githubusercontent.com/$slug/$branch/$safePath")
                                    .header("User-Agent", "AegisAgent-Android/1.0")
                                    .apply {
                                        if (optionalGithubToken.isNotBlank()) {
                                            header("Authorization", "Bearer ${optionalGithubToken.trim()}")
                                        }
                                    }
                                    .get()
                                    .build()
                                httpClient.newCall(contentRequest).execute().use { response ->
                                    if (!response.isSuccessful) {
                                        throw IllegalStateException("Could not download '$path' (HTTP ${response.code}).")
                                    }
                                    val content = response.body?.string().orEmpty()
                                    if (content.isNotBlank()) {
                                        entries.add(
                                            StarterFileSeed(
                                                path = safePath,
                                                language = "markdown",
                                                content = content.take(20_000)
                                            )
                                        )
                                    }
                                }
                            }
                            if (entries.isEmpty()) {
                                throw IllegalStateException("No readable Markdown knowledge files were downloaded from '$slug'.")
                            }
                            Result.success(GitHubKnowledgeImportSummary(slug, branch, entries))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }
            }

            if (candidatePaths.isEmpty()) {
                throw IllegalStateException(
                    "No supported source files (.py, .ts, .kt, .rs, .go, .json, .toml, .md under 65KB) found in '$slug'."
                )
            }

            // Prioritize source code files over docs when selecting up to maxFiles
            val prioritized = candidatePaths.sortedWith(
                compareBy<String> { path ->
                    when {
                        path.endsWith(".md", ignoreCase = true) -> 2
                        path.endsWith(".json", ignoreCase = true) || path.endsWith(".toml", ignoreCase = true) -> 1
                        else -> 0
                    }
                }.thenBy { it.length }
            ).take(maxFiles.coerceIn(1, 16))

            val downloaded = mutableListOf<StarterFileSeed>()
            for (relPath in prioritized) {
                val safePath = AegisFirestoreRepository.normalizeSafePath(relPath)
                val rawUrl = "https://raw.githubusercontent.com/$slug/$defaultBranch/$safePath"
                val rawReq = Request.Builder()
                    .url(rawUrl)
                    .header("User-Agent", "AegisAgent-Android/1.0")
                    .apply {
                        if (optionalGithubToken.isNotBlank()) {
                            header("Authorization", "Bearer ${optionalGithubToken.trim()}")
                        }
                    }
                    .build()

                httpClient.newCall(rawReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val content = resp.body?.string().orEmpty()
                        if (content.isNotBlank()) {
                            downloaded.add(
                                StarterFileSeed(
                                    path = safePath,
                                    language = AegisFirestoreRepository.inferLanguage(safePath),
                                    content = content.take(90_000)
                                )
                            )
                        }
                    }
                }
            }

            if (downloaded.isEmpty()) {
                throw IllegalStateException("Unable to download source file contents from '$slug'.")
            }

            Result.success(
                GitHubImportSummary(
                    repoSlug = slug,
                    branch = defaultBranch,
                    importedFiles = downloaded
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
