package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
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
    val githubPersonalToken: String = "",
    val aiProvider: String = "firebase",
    val aiModel: String = "gemini-4-hydrogen",
    val aiApiKey: String = "",
    val aiBaseUrl: String = ""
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
    private val aiProviderKey = stringPreferencesKey("ai_provider")
    private val aiModelKey = stringPreferencesKey("ai_model")
    private val aiApiKeyKey = stringPreferencesKey("ai_api_key_encrypted")
    private val aiBaseUrlKey = stringPreferencesKey("ai_base_url")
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
            githubPersonalToken = prefs[githubTokenKey].orEmpty(),
            aiProvider = prefs[aiProviderKey] ?: "firebase",
            aiModel = prefs[aiModelKey] ?: "gemini-4-hydrogen",
            aiApiKey = prefs[aiApiKeyKey]?.let(::decrypt).orEmpty(),
            aiBaseUrl = prefs[aiBaseUrlKey].orEmpty()
        )
    }

    suspend fun saveConfig(config: OutboundIntegrationConfig) {
        context.aegisPrefs.edit { prefs ->
            prefs[slackKey] = config.slackWebhookUrl.trim()
            prefs[githubRepoKey] = config.githubRepoTarget.trim()
            prefs[githubTokenKey] = config.githubPersonalToken.trim()
            prefs[aiProviderKey] = config.aiProvider.trim().ifBlank { "firebase" }
            prefs[aiModelKey] = config.aiModel.trim().ifBlank { "gemini-4-hydrogen" }
            prefs[aiApiKeyKey] = encrypt(config.aiApiKey.trim())
            prefs[aiBaseUrlKey] = config.aiBaseUrl.trim()
        }
    }

    private fun encrypt(value: String): String {
        if (value.isBlank()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateEncryptionKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        if (value.isBlank()) return ""
        try {
            val payload = Base64.decode(value, Base64.NO_WRAP)
            require(payload.size > GCM_IV_BYTES) { "Stored AI credential is malformed." }
            val iv = payload.copyOfRange(0, GCM_IV_BYTES)
            val encrypted = payload.copyOfRange(GCM_IV_BYTES, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateEncryptionKey(),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            return String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not decrypt the saved AI provider key. Re-enter it in System settings.",
                e
            )
        }
    }

    private fun getOrCreateEncryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(AI_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                AI_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val AI_KEY_ALIAS = "aegis_ai_provider_key"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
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
