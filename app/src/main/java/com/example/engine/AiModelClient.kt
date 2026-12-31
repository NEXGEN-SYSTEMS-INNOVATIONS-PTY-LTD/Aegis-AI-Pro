package com.example.engine

import com.example.data.OutboundIntegrationConfig
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class AiProviderOption(
    val id: String,
    val label: String,
    val defaultBaseUrl: String = ""
)

data class AiModelResponse(
    val text: String,
    val model: String
)

object AiModelClient {
    val providers = listOf(
        AiProviderOption("firebase", "Firebase AI (Gemini)"),
        AiProviderOption("gemini", "Google Gemini API", "https://generativelanguage.googleapis.com"),
        AiProviderOption("openai", "OpenAI", "https://api.openai.com/v1"),
        AiProviderOption("anthropic", "Anthropic", "https://api.anthropic.com"),
        AiProviderOption("openrouter", "OpenRouter", "https://openrouter.ai/api/v1"),
        AiProviderOption("xai", "xAI", "https://api.x.ai/v1"),
        AiProviderOption("deepseek", "DeepSeek", "https://api.deepseek.com/v1"),
        AiProviderOption("groq", "Groq", "https://api.groq.com/openai/v1"),
        AiProviderOption("mistral", "Mistral", "https://api.mistral.ai/v1"),
        AiProviderOption("together", "Together AI", "https://api.together.xyz/v1"),
        AiProviderOption("fireworks", "Fireworks AI", "https://api.fireworks.ai/inference/v1"),
        AiProviderOption("custom", "OpenAI-compatible endpoint")
    )

    private val firebaseModels = listOf(
        "gemini-4-hydrogen",
        "gemini-3.5-flash-lite",
        "gemini-2.5-pro",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite"
    )
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(100, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun provider(id: String): AiProviderOption =
        providers.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Unsupported AI provider '$id'.")

    suspend fun fetchModels(config: OutboundIntegrationConfig): List<String> =
        withContext(Dispatchers.IO) {
            val provider = provider(config.aiProvider)
            if (provider.id == "firebase") return@withContext firebaseModels
            require(config.aiApiKey.isNotBlank()) { "Enter an API key before loading models." }
            val request = when (provider.id) {
                "gemini" -> Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
                    .header("x-goog-api-key", config.aiApiKey)
                    .get()
                    .build()
                "anthropic" -> Request.Builder()
                    .url("${provider.defaultBaseUrl}/v1/models?limit=1000")
                    .header("x-api-key", config.aiApiKey)
                    .header("anthropic-version", "2023-06-01")
                    .get()
                    .build()
                else -> Request.Builder()
                    .url("${resolveBaseUrl(config)}/models")
                    .header("Authorization", "Bearer ${config.aiApiKey}")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            }
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                ensureSuccessful(response.code, body, "Model catalog request")
                parseModels(provider.id, JSONObject(body))
            }
        }

    suspend fun generateStructuredJson(
        prompt: String,
        systemPrompt: String,
        config: OutboundIntegrationConfig
    ): AiModelResponse = withContext(Dispatchers.IO) {
        require(config.aiApiKey.isNotBlank()) {
            "Enter an API key for ${provider(config.aiProvider).label} in System settings."
        }
        val model = config.aiModel.trim()
        require(model.isNotBlank()) { "Select a model in System settings." }
        val promptWithContract = buildString {
            append(prompt)
            append(
                "\n\nReturn exactly one valid JSON object, without Markdown fences or explanatory text. " +
                    "Follow the output fields and constraints specified in the system instructions."
            )
        }
        val request = when (config.aiProvider) {
            "gemini" -> {
                val cleanModel = model.removePrefix("models/")
                require(Regex("^[A-Za-z0-9._-]+$").matches(cleanModel)) {
                    "Gemini model IDs may contain only letters, numbers, dots, underscores, and hyphens."
                }
                Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")
                    .header("x-goog-api-key", config.aiApiKey)
                    .post(
                        JSONObject()
                            .put("systemInstruction", partsContent(systemPrompt))
                            .put("contents", JSONArray().put(messageContent(promptWithContract)))
                            .put(
                                "generationConfig",
                                JSONObject()
                                    .put("responseMimeType", "application/json")
                                    .put("temperature", 0.15)
                                    .put("maxOutputTokens", 8192)
                            )
                            .toString()
                            .toRequestBody(jsonMediaType)
                    )
                    .build()
            }
            "anthropic" -> Request.Builder()
                .url("${provider("anthropic").defaultBaseUrl}/v1/messages")
                .header("x-api-key", config.aiApiKey)
                .header("anthropic-version", "2023-06-01")
                .post(
                    JSONObject()
                        .put("model", model)
                        .put("max_tokens", 8192)
                        .put("system", systemPrompt)
                        .put(
                            "messages",
                            JSONArray().put(
                                JSONObject()
                                    .put("role", "user")
                                    .put("content", promptWithContract)
                            )
                        )
                        .toString()
                        .toRequestBody(jsonMediaType)
                )
                .build()
            else -> Request.Builder()
                .url("${resolveBaseUrl(config)}/chat/completions")
                .header("Authorization", "Bearer ${config.aiApiKey}")
                .header("Accept", "application/json")
                .post(
                    JSONObject()
                        .put("model", model)
                        .put("response_format", JSONObject().put("type", "json_object"))
                        .put(
                            "messages",
                            JSONArray()
                                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                                .put(JSONObject().put("role", "user").put("content", promptWithContract))
                        )
                        .toString()
                        .toRequestBody(jsonMediaType)
                )
                .build()
        }

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            ensureSuccessful(response.code, body, "AI generation request")
            val generatedText = parseGeneratedText(config.aiProvider, JSONObject(body))
            AiModelResponse(
                text = normalizeJsonObject(generatedText),
                model = "${config.aiProvider}/${config.aiModel}"
            )
        }
    }

    private fun resolveBaseUrl(config: OutboundIntegrationConfig): String {
        val option = provider(config.aiProvider)
        val raw = config.aiBaseUrl.trim().ifBlank { option.defaultBaseUrl }.trimEnd('/')
        val uri = try {
            URI(raw)
        } catch (e: Exception) {
            throw IllegalArgumentException("Enter a valid HTTPS API base URL.", e)
        }
        val host = uri.host
        require(
            uri.scheme == "https" ||
                (uri.scheme == "http" && host != null && host in setOf("localhost", "127.0.0.1", "10.0.2.2"))
        ) {
            "AI provider endpoints must use HTTPS (HTTP is allowed only for localhost)."
        }
        require(host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "Enter a valid API base URL without credentials, query parameters, or fragments."
        }
        return raw
    }

    private fun parseModels(providerId: String, root: JSONObject): List<String> {
        val models = root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
        return buildList {
            for (index in 0 until models.length()) {
                val item = models.optJSONObject(index) ?: continue
                if (providerId == "gemini") {
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    if (methods != null && (0 until methods.length()).none { methods.optString(it) == "generateContent" }) {
                        continue
                    }
                }
                val name = when (providerId) {
                    "gemini" -> item.optString("name").removePrefix("models/")
                    else -> item.optString("id")
                }
                if (name.isNotBlank()) add(name)
            }
        }.distinct().sorted()
    }

    private fun parseGeneratedText(providerId: String, root: JSONObject): String = when (providerId) {
        "gemini" -> root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.let { parts ->
                (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
                    .joinToString("")
            }.orEmpty()
        "anthropic" -> root.optJSONArray("content")
            ?.let { content ->
                (0 until content.length()).mapNotNull { content.optJSONObject(it)?.optString("text") }
                    .joinToString("")
            }.orEmpty()
        else -> root.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
    }

    private fun partsContent(text: String): JSONObject =
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun messageContent(text: String): JSONObject = JSONObject()
        .put("role", "user")
        .put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun normalizeJsonObject(raw: String): String {
        val text = raw.trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end >= start) {
            "The selected model did not return a JSON object."
        }
        val json = text.substring(start, end + 1)
        try {
            JSONObject(json)
        } catch (e: Exception) {
            throw IllegalStateException("The selected model returned invalid JSON.", e)
        }
        return json
    }

    private fun ensureSuccessful(code: Int, body: String, operation: String) {
        if (code in 200..299) return
        val detail = try {
            val root = JSONObject(body)
            root.optJSONObject("error")?.optString("message")
                ?: root.optString("message").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        throw IllegalStateException(
            "$operation failed (HTTP $code)${detail?.let { ": ${it.take(500)}" }.orEmpty()}"
        )
    }
}
