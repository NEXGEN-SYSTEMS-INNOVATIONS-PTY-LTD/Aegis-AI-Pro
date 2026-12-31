package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private val Context.aegisPrefs by preferencesDataStore(name = "aegis_integrations_prefs")

data class OutboundIntegrationConfig(
    val slackWebhookUrl: String = "",
    val githubRepoTarget: String = "",
    val githubPersonalToken: String = ""
)

data class DoctorCheckResult(
    val name: String,
    val passed: Boolean,
    val detail: String,
    val required: Boolean = true
)

class IntegrationPreferencesManager(private val context: Context) {

    private val slackKey = stringPreferencesKey("slack_webhook_url")
    private val githubRepoKey = stringPreferencesKey("github_repo_target")
    private val githubTokenKey = stringPreferencesKey("github_personal_token")
    private val darkThemeKey = booleanPreferencesKey("dark_theme_enabled")

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val darkThemeFlow: Flow<Boolean> = context.aegisPrefs.data.map { prefs ->
        prefs[darkThemeKey] ?: true
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.aegisPrefs.edit { prefs ->
            prefs[darkThemeKey] = enabled
        }
    }

    val configFlow: Flow<OutboundIntegrationConfig> = context.aegisPrefs.data.map { prefs ->
        OutboundIntegrationConfig(
            slackWebhookUrl = prefs[slackKey].orEmpty(),
            githubRepoTarget = prefs[githubRepoKey].orEmpty(),
            githubPersonalToken = prefs[githubTokenKey].orEmpty()
        )
    }

    suspend fun saveConfig(config: OutboundIntegrationConfig) {
        context.aegisPrefs.edit { prefs ->
            prefs[slackKey] = config.slackWebhookUrl.trim()
            prefs[githubRepoKey] = config.githubRepoTarget.trim()
            prefs[githubTokenKey] = config.githubPersonalToken.trim()
        }
    }

    suspend fun dispatchRunNotifications(
        runId: String,
        goal: String,
        status: String,
        summaryMarkdown: String
    ): List<String> = withContext(Dispatchers.IO) {
        val cfg = configFlow.first()
        val results = mutableListOf<String>()
        val jsonMedia = "application/json; charset=utf-8".toMediaType()

        if (cfg.slackWebhookUrl.startsWith("https://")) {
            try {
                val icon = if (status == "completed") ":white_check_mark:" else ":warning:"
                val payload = JSONObject().apply {
                    put(
                        "text",
                        "$icon *Aegis Run `$runId` — ${status.uppercase()}*\n• *Goal*: ${goal.take(220)}"
                    )
                }
                val req = Request.Builder()
                    .url(cfg.slackWebhookUrl)
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    results.add("Slack webhook: HTTP ${resp.code}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results.add("Slack webhook failed: ${e.localizedMessage ?: "Network error"}")
            }
        }

        // Format: owner/repo#123
        val ghMatch = Regex("^([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)#(\\d+)$")
            .matchEntire(cfg.githubRepoTarget)
        if (ghMatch != null && cfg.githubPersonalToken.isNotBlank()) {
            try {
                val repoFull = ghMatch.groupValues[1]
                val issueNum = ghMatch.groupValues[2]
                val apiUrl = "https://api.github.com/repos/$repoFull/issues/$issueNum/comments"
                val payload = JSONObject().apply {
                    put(
                        "body",
                        "### Aegis Autonomous Run `$runId` — `${status.uppercase()}`\n\n$summaryMarkdown"
                    )
                }
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${cfg.githubPersonalToken}")
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    results.add("GitHub Issue #$issueNum comment: HTTP ${resp.code}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results.add("GitHub comment failed: ${e.localizedMessage ?: "Network error"}")
            }
        }

        results
    }
}
