package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.local.ProviderVaultState
import com.example.data.model.ChatMessage
import com.example.util.UploadedAttachment
import com.example.video.VideoAspectRatio
import com.example.video.VideoSceneSpec
import com.example.video.VideoStoryboard
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class AiGenerationResult(
    val text: String,
    val providerId: String,
    val modelId: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val estimatedCostUsd: Double,
    val usedFallback: Boolean,
    val tokenCountsEstimated: Boolean = false
)

data class ProviderStatusResult(
    val provider: AiProviderId,
    val connected: Boolean,
    val latencyMs: Long,
    val message: String
)

class AiRouterRepository {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val TAG = "AiRouter"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }

    fun isProviderConfigured(provider: AiProviderId, vault: ProviderVaultState): Boolean = when (provider) {
        AiProviderId.GEMINI -> true
        AiProviderId.CLAUDE -> vault.claudeApiKey.isNotBlank()
        AiProviderId.OPENAI -> vault.openaiApiKey.isNotBlank()
        AiProviderId.CUSTOM -> vault.customBaseUrl.isNotBlank() && vault.customApiKey.isNotBlank()
    }

    private fun thinkingLevelFor(modelId: String): ThinkingLevel = when (modelId) {
        "gemini-3.5-flash-lite" -> ThinkingLevel.MINIMAL
        else -> ThinkingLevel.LOW // Required for gemini-4-hydrogen & gemini-3.8-flash (MINIMAL fails with 400)
    }

    private fun createGeminiModel(modelId: String, systemInstructionText: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelId,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = thinkingLevelFor(modelId)
                }
            },
            systemInstruction = content { text(systemInstructionText) }
        )

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        val msg = e.message.orEmpty().lowercase()
        return msg.contains("429") || msg.contains("503") || msg.contains("timeout")
    }

    suspend fun generateStreaming(
        provider: AiProviderId,
        modelId: String,
        module: AiModuleSpec,
        language: PreferredLanguage,
        history: List<ChatMessage>,
        userPrompt: String,
        attachment: UploadedAttachment?,
        vault: ProviderVaultState,
        autoFallbackEnabled: Boolean,
        onChunk: (String) -> Unit
    ): AiGenerationResult {
        val systemInstruction = buildString {
            append(module.systemPrompt)
            append("\n\nLanguage guidance: ")
            append(language.instruction)
        }

        val effectivePrompt = buildString {
            if (attachment != null && !attachment.extractedText.isNullOrBlank()) {
                append("[Attached File: ${attachment.fileName}]\n")
                append(attachment.extractedText.take(24_000))
                append("\n\n[User Request]\n")
            }
            append(userPrompt)
        }

        return when (provider) {
            AiProviderId.GEMINI -> generateWithGemini(
                primaryModelId = modelId.ifBlank { "gemini-4-hydrogen" },
                systemInstruction = systemInstruction,
                history = history,
                prompt = effectivePrompt,
                bitmaps = attachment?.bitmaps.orEmpty(),
                allowFallback = autoFallbackEnabled,
                onChunk = onChunk
            )
            AiProviderId.CLAUDE -> {
                if (vault.claudeApiKey.isBlank()) {
                    throw IllegalStateException("Anthropic Claude requires your API key and billing setup in Providers.")
                }
                try {
                    withTimeout(PRIMARY_TIMEOUT_MS) {
                        generateWithClaude(
                            apiKey = vault.claudeApiKey,
                            modelId = modelId.ifBlank { vault.claudeModelId },
                            systemInstruction = systemInstruction,
                            history = history,
                            prompt = effectivePrompt,
                            bitmaps = attachment?.bitmaps.orEmpty(),
                            onChunk = onChunk
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (autoFallbackEnabled) {
                        Log.w(TAG, "Claude timed out; falling back to Gemini Flash-Lite", e)
                        onChunk("") // reset stream preview on fallback
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (autoFallbackEnabled && isTransientAiFailure(e)) {
                        Log.w(TAG, "Claude transient failure; falling back to Gemini Flash-Lite", e)
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                }
            }
            AiProviderId.OPENAI -> {
                if (vault.openaiApiKey.isBlank()) {
                    throw IllegalStateException("OpenAI requires your API key and billing setup in Providers.")
                }
                try {
                    withTimeout(PRIMARY_TIMEOUT_MS) {
                        generateWithOpenAiCompatible(
                            providerId = AiProviderId.OPENAI.id,
                            baseUrl = "https://api.openai.com/v1",
                            apiKey = vault.openaiApiKey,
                            modelId = modelId.ifBlank { vault.openaiModelId },
                            systemInstruction = systemInstruction,
                            history = history,
                            prompt = effectivePrompt,
                            bitmaps = attachment?.bitmaps.orEmpty(),
                            onChunk = onChunk
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (autoFallbackEnabled) {
                        Log.w(TAG, "OpenAI timed out; falling back to Gemini Flash-Lite", e)
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (autoFallbackEnabled && isTransientAiFailure(e)) {
                        Log.w(TAG, "OpenAI transient failure; falling back to Gemini Flash-Lite", e)
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                }
            }
            AiProviderId.CUSTOM -> {
                if (vault.customBaseUrl.isBlank() || vault.customApiKey.isBlank()) {
                    throw IllegalStateException("Custom compatible provider requires a Base URL and API key in Providers.")
                }
                try {
                    withTimeout(PRIMARY_TIMEOUT_MS) {
                        generateWithOpenAiCompatible(
                            providerId = AiProviderId.CUSTOM.id,
                            baseUrl = vault.customBaseUrl,
                            apiKey = vault.customApiKey,
                            modelId = modelId.ifBlank { vault.customModelId },
                            systemInstruction = systemInstruction,
                            history = history,
                            prompt = effectivePrompt,
                            bitmaps = attachment?.bitmaps.orEmpty(),
                            onChunk = onChunk
                        )
                    }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (autoFallbackEnabled) {
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (autoFallbackEnabled && isTransientAiFailure(e)) {
                        generateWithGeminiFallbackDirect(
                            systemInstruction, history, effectivePrompt, attachment?.bitmaps.orEmpty(), onChunk
                        )
                    } else throw e
                }
            }
        }
    }

    private suspend fun generateWithGeminiFallbackDirect(
        systemInstruction: String,
        history: List<ChatMessage>,
        prompt: String,
        bitmaps: List<Bitmap>,
        onChunk: (String) -> Unit
    ): AiGenerationResult {
        val fallbackId = "gemini-3.5-flash-lite"
        val model = createGeminiModel(fallbackId, systemInstruction)
        return withTimeout(FALLBACK_TIMEOUT_MS) {
            executeGeminiCall(model, fallbackId, history, prompt, bitmaps, usedFallback = true, onChunk = onChunk)
        }
    }

    private suspend fun generateWithGemini(
        primaryModelId: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        prompt: String,
        bitmaps: List<Bitmap>,
        allowFallback: Boolean,
        onChunk: (String) -> Unit
    ): AiGenerationResult {
        val primaryModel = createGeminiModel(primaryModelId, systemInstruction)
        val fallbackId = "gemini-3.5-flash-lite"

        return try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                executeGeminiCall(
                    model = primaryModel,
                    modelId = primaryModelId,
                    history = history,
                    prompt = prompt,
                    bitmaps = bitmaps,
                    usedFallback = false,
                    onChunk = onChunk
                )
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (!allowFallback || primaryModelId == fallbackId) throw e
            Log.w(TAG, "Primary Gemini timed out; failing over to $fallbackId", e)
            val fallbackModel = createGeminiModel(fallbackId, systemInstruction)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                executeGeminiCall(
                    model = fallbackModel,
                    modelId = fallbackId,
                    history = history,
                    prompt = prompt,
                    bitmaps = bitmaps,
                    usedFallback = true,
                    onChunk = onChunk
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!allowFallback || primaryModelId == fallbackId || !isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary Gemini hit transient error; failing over to $fallbackId", e)
            val fallbackModel = createGeminiModel(fallbackId, systemInstruction)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                executeGeminiCall(
                    model = fallbackModel,
                    modelId = fallbackId,
                    history = history,
                    prompt = prompt,
                    bitmaps = bitmaps,
                    usedFallback = true,
                    onChunk = onChunk
                )
            }
        }
    }

    private suspend fun executeGeminiCall(
        model: GenerativeModel,
        modelId: String,
        history: List<ChatMessage>,
        prompt: String,
        bitmaps: List<Bitmap>,
        usedFallback: Boolean,
        onChunk: (String) -> Unit
    ): AiGenerationResult {
        val chatHistory: List<Content> = history
            .filter { !it.errorFlag && it.content.isNotBlank() }
            .takeLast(16)
            .map { msg ->
                val role = if (msg.role == "USER") "user" else "model"
                content(role) { text(msg.content) }
            }

        val userContent = content("user") {
            bitmaps.take(3).forEach { bmp -> image(bmp) }
            text(prompt)
        }

        val accumulated = StringBuilder()
        var promptTokens = 0L
        var candidateTokens = 0L

        if (bitmaps.isEmpty() && chatHistory.isNotEmpty()) {
            val chat = model.startChat(history = chatHistory)
            chat.sendMessageStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
                chunk.usageMetadata?.let { meta ->
                    val pCount = meta.promptTokenCount ?: 0
                    val cCount = meta.candidatesTokenCount ?: 0
                    if (pCount > 0) promptTokens = pCount.toLong()
                    if (cCount > 0) candidateTokens = cCount.toLong()
                }
            }
        } else {
            val fullContents = if (chatHistory.isEmpty()) listOf(userContent) else chatHistory + userContent
            model.generateContentStream(fullContents).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
                chunk.usageMetadata?.let { meta ->
                    val pCount = meta.promptTokenCount ?: 0
                    val cCount = meta.candidatesTokenCount ?: 0
                    if (pCount > 0) promptTokens = pCount.toLong()
                    if (cCount > 0) candidateTokens = cCount.toLong()
                }
            }
        }

        val finalText = accumulated.toString().trim()
        if (finalText.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }

        val estimated = promptTokens == 0L && candidateTokens == 0L
        val finalInput = if (promptTokens > 0L) promptTokens else estimateTokenCount(prompt)
        val finalOutput = if (candidateTokens > 0L) candidateTokens else estimateTokenCount(finalText)

        return AiGenerationResult(
            text = finalText,
            providerId = AiProviderId.GEMINI.id,
            modelId = modelId,
            inputTokens = finalInput,
            outputTokens = finalOutput,
            estimatedCostUsd = AiModelCatalog.estimateCostUsd(modelId, finalInput, finalOutput),
            usedFallback = usedFallback,
            tokenCountsEstimated = estimated
        )
    }

    private suspend fun generateWithClaude(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        prompt: String,
        bitmaps: List<Bitmap>,
        onChunk: (String) -> Unit
    ): AiGenerationResult = withContext(Dispatchers.IO) {
        val messagesArr = JSONArray()
        history.filter { !it.errorFlag && it.content.isNotBlank() }.takeLast(12).forEach { msg ->
            messagesArr.put(
                JSONObject().apply {
                    put("role", if (msg.role == "USER") "user" else "assistant")
                    put("content", msg.content)
                }
            )
        }

        val userContentArr = JSONArray()
        bitmaps.take(3).forEach { bmp ->
            val b64 = bitmapToBase64Jpeg(bmp)
            userContentArr.put(
                JSONObject().apply {
                    put("type", "image")
                    put("source", JSONObject().apply {
                        put("type", "base64")
                        put("media_type", "image/jpeg")
                        put("data", b64)
                    })
                }
            )
        }
        userContentArr.put(JSONObject().apply {
            put("type", "text")
            put("text", prompt)
        })
        messagesArr.put(JSONObject().apply {
            put("role", "user")
            put("content", userContentArr)
        })

        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", 2048)
            put("stream", true)
            put("system", systemInstruction)
            put("messages", messagesArr)
        }

        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val accumulated = StringBuilder()
        var inputTokens = 0L
        var outputTokens = 0L

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty()
                throw IllegalStateException("Claude HTTP ${response.code}: ${extractApiError(errBody)}")
            }
            val source = response.body?.source() ?: throw IllegalStateException("Empty Claude response stream")
            while (!source.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (line.startsWith("data:")) {
                    val dataStr = line.removePrefix("data:").trim()
                    if (dataStr == "[DONE]" || dataStr.isEmpty()) continue
                    val json = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    when (json.optString("type")) {
                        "message_start" -> {
                            val usage = json.optJSONObject("message")?.optJSONObject("usage")
                            if (usage != null) inputTokens = usage.optLong("input_tokens", inputTokens)
                        }
                        "content_block_delta" -> {
                            val textDelta = json.optJSONObject("delta")?.optString("text").orEmpty()
                            if (textDelta.isNotEmpty()) {
                                accumulated.append(textDelta)
                                onChunk(accumulated.toString())
                            }
                        }
                        "message_delta" -> {
                            val usage = json.optJSONObject("usage")
                            if (usage != null) outputTokens = usage.optLong("output_tokens", outputTokens)
                        }
                    }
                }
            }
        }

        val finalText = accumulated.toString().trim()
        if (finalText.isBlank()) throw IllegalStateException("Claude returned an empty response.")
        val estimated = inputTokens == 0L && outputTokens == 0L
        val finalIn = if (inputTokens > 0L) inputTokens else estimateTokenCount(prompt)
        val finalOut = if (outputTokens > 0L) outputTokens else estimateTokenCount(finalText)

        AiGenerationResult(
            text = finalText,
            providerId = AiProviderId.CLAUDE.id,
            modelId = modelId,
            inputTokens = finalIn,
            outputTokens = finalOut,
            estimatedCostUsd = AiModelCatalog.estimateCostUsd(modelId, finalIn, finalOut),
            usedFallback = false,
            tokenCountsEstimated = estimated
        )
    }

    private suspend fun generateWithOpenAiCompatible(
        providerId: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        prompt: String,
        bitmaps: List<Bitmap>,
        onChunk: (String) -> Unit
    ): AiGenerationResult = withContext(Dispatchers.IO) {
        val messagesArr = JSONArray()
        messagesArr.put(JSONObject().apply {
            put("role", "system")
            put("content", systemInstruction)
        })
        history.filter { !it.errorFlag && it.content.isNotBlank() }.takeLast(12).forEach { msg ->
            messagesArr.put(JSONObject().apply {
                put("role", if (msg.role == "USER") "user" else "assistant")
                put("content", msg.content)
            })
        }

        if (bitmaps.isNotEmpty()) {
            val parts = JSONArray()
            parts.put(JSONObject().apply {
                put("type", "text")
                put("text", prompt)
            })
            bitmaps.take(3).forEach { bmp ->
                val b64 = bitmapToBase64Jpeg(bmp)
                parts.put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().apply {
                        put("url", "data:image/jpeg;base64,$b64")
                    })
                })
            }
            messagesArr.put(JSONObject().apply {
                put("role", "user")
                put("content", parts)
            })
        } else {
            messagesArr.put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            })
        }

        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("stream", true)
            if (providerId == AiProviderId.OPENAI.id) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
            put("messages", messagesArr)
        }

        val cleanBase = baseUrl.trim().trimEnd('/')
        val request = Request.Builder()
            .url("$cleanBase/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val accumulated = StringBuilder()
        var inputTokens = 0L
        var outputTokens = 0L

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty()
                throw IllegalStateException("HTTP ${response.code}: ${extractApiError(errBody)}")
            }
            val source = response.body?.source() ?: throw IllegalStateException("Empty response stream")
            while (!source.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (line.startsWith("data:")) {
                    val dataStr = line.removePrefix("data:").trim()
                    if (dataStr == "[DONE]") break
                    if (dataStr.isEmpty()) continue
                    val json = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    val choices = json.optJSONArray("choices")
                    if (choices != null && choices.length() > 0) {
                        val delta = choices.getJSONObject(0).optJSONObject("delta")
                        val tokenText = delta?.optString("content").orEmpty()
                        if (tokenText.isNotEmpty()) {
                            accumulated.append(tokenText)
                            onChunk(accumulated.toString())
                        }
                    }
                    val usage = json.optJSONObject("usage")
                    if (usage != null) {
                        inputTokens = usage.optLong("prompt_tokens", inputTokens)
                        outputTokens = usage.optLong("completion_tokens", outputTokens)
                    }
                }
            }
        }

        val finalText = accumulated.toString().trim()
        if (finalText.isBlank()) throw IllegalStateException("Provider returned an empty response.")
        val estimated = inputTokens == 0L && outputTokens == 0L
        val finalIn = if (inputTokens > 0L) inputTokens else estimateTokenCount(prompt)
        val finalOut = if (outputTokens > 0L) outputTokens else estimateTokenCount(finalText)

        AiGenerationResult(
            text = finalText,
            providerId = providerId,
            modelId = modelId,
            inputTokens = finalIn,
            outputTokens = finalOut,
            estimatedCostUsd = AiModelCatalog.estimateCostUsd(modelId, finalIn, finalOut),
            usedFallback = false,
            tokenCountsEstimated = estimated
        )
    }

    suspend fun testConnection(
        provider: AiProviderId,
        vault: ProviderVaultState
    ): ProviderStatusResult {
        val start = System.currentTimeMillis()
        return when (provider) {
            AiProviderId.GEMINI -> {
                try {
                    val model = createGeminiModel("gemini-3.5-flash-lite", "Respond briefly.")
                    val resp = withTimeout(15_000L) { model.generateContent("Reply with: OK") }
                    val elapsed = System.currentTimeMillis() - start
                    if (!resp.text.isNullOrBlank()) {
                        ProviderStatusResult(provider, true, elapsed, "Connected via Firebase AI Logic (${elapsed}ms)")
                    } else {
                        ProviderStatusResult(provider, false, elapsed, "Empty response from Gemini")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val elapsed = System.currentTimeMillis() - start
                    ProviderStatusResult(provider, false, elapsed, e.localizedMessage ?: "Gemini connection failed")
                }
            }
            AiProviderId.CLAUDE -> withContext(Dispatchers.IO) {
                if (vault.claudeApiKey.isBlank()) {
                    return@withContext ProviderStatusResult(provider, false, 0L, "Requires Anthropic API key & billing")
                }
                try {
                    val payload = JSONObject().apply {
                        put("model", vault.claudeModelId)
                        put("max_tokens", 8)
                        put("messages", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("content", "OK")
                        }))
                    }
                    val req = Request.Builder()
                        .url("https://api.anthropic.com/v1/messages")
                        .header("x-api-key", vault.claudeApiKey)
                        .header("anthropic-version", "2023-06-01")
                        .header("content-type", "application/json")
                        .post(payload.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val elapsed = System.currentTimeMillis() - start
                        if (resp.isSuccessful) {
                            ProviderStatusResult(provider, true, elapsed, "Claude API verified (${elapsed}ms)")
                        } else {
                            val err = extractApiError(resp.body?.string().orEmpty())
                            ProviderStatusResult(provider, false, elapsed, "HTTP ${resp.code}: $err")
                        }
                    }
                } catch (e: Exception) {
                    val elapsed = System.currentTimeMillis() - start
                    ProviderStatusResult(provider, false, elapsed, e.localizedMessage ?: "Connection error")
                }
            }
            AiProviderId.OPENAI -> withContext(Dispatchers.IO) {
                if (vault.openaiApiKey.isBlank()) {
                    return@withContext ProviderStatusResult(provider, false, 0L, "Requires OpenAI API key & billing")
                }
                testOpenAiModelsEndpoint(provider, "https://api.openai.com/v1", vault.openaiApiKey, start)
            }
            AiProviderId.CUSTOM -> withContext(Dispatchers.IO) {
                if (vault.customBaseUrl.isBlank() || vault.customApiKey.isBlank()) {
                    return@withContext ProviderStatusResult(provider, false, 0L, "Requires Endpoint URL & API key")
                }
                testOpenAiModelsEndpoint(provider, vault.customBaseUrl, vault.customApiKey, start)
            }
        }
    }

    private fun testOpenAiModelsEndpoint(
        provider: AiProviderId,
        baseUrl: String,
        apiKey: String,
        startMs: Long
    ): ProviderStatusResult {
        return try {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/models")
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - startMs
                if (resp.isSuccessful) {
                    ProviderStatusResult(provider, true, elapsed, "Connected & authenticated (${elapsed}ms)")
                } else {
                    val err = extractApiError(resp.body?.string().orEmpty())
                    ProviderStatusResult(provider, false, elapsed, "HTTP ${resp.code}: $err")
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startMs
            ProviderStatusResult(provider, false, elapsed, e.localizedMessage ?: "Connection error")
        }
    }

    private fun extractApiError(rawBody: String): String {
        if (rawBody.isBlank()) return "Unknown error"
        return try {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: rawBody.take(180)
        } catch (_: Exception) {
            rawBody.take(180)
        }
    }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap): String {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    private fun estimateTokenCount(text: String): Long =
        (text.length / 4L).coerceAtLeast(1L)

    suspend fun writeVideoScript(
        topic: String,
        durationSeconds: Int,
        language: PreferredLanguage
    ): AiGenerationResult {
        val clampedSec = durationSeconds.coerceIn(10, 60)
        val systemInstruction = """
            You are an expert short-form video scriptwriter for YouTube, Instagram Reels, and Shorts.
            Write a crisp, engaging spoken video script tailored strictly for a $clampedSec-second video.
            Keep sentences punchy and visual, ready to be converted into scene cards.
            Return ONLY the script text (no markdown headers or explanations).
            Language instruction: ${language.instruction}
        """.trimIndent()

        val userPrompt = "Write a $clampedSec-second video script about: ${topic.trim()}"
        return generateWithGemini(
            primaryModelId = "gemini-4-hydrogen",
            systemInstruction = systemInstruction,
            history = emptyList(),
            prompt = userPrompt,
            bitmaps = emptyList(),
            allowFallback = true,
            onChunk = {}
        )
    }

    suspend fun generateVideoStoryboard(
        script: String,
        targetDurationSeconds: Int,
        language: PreferredLanguage
    ): Pair<VideoStoryboard, AiGenerationResult> {
        val clampedTotal = targetDurationSeconds.coerceIn(10, 60)
        val desiredScenes = when {
            clampedTotal <= 15 -> 3
            clampedTotal <= 30 -> 5
            clampedTotal <= 45 -> 6
            else -> 8
        }

        val storyboardSchema = Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Short punchy title for the video"),
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "sceneNumber" to Schema.integer(description = "1-based index of the scene"),
                            "durationSeconds" to Schema.integer(description = "Duration of this scene in whole seconds"),
                            "headline" to Schema.string(description = "2 to 5 impactful words displayed as scene title"),
                            "captionText" to Schema.string(description = "Clear spoken caption or narration line for this scene (max 140 chars)"),
                            "visualPrompt" to Schema.string(description = "Detailed cinematic English visual prompt describing the scene artwork with lighting and composition"),
                            "accentHex" to Schema.string(description = "Vibrant hex color like #38BDF8 or #F59E0B"),
                            "animationTheme" to Schema.enumeration(
                                values = listOf("ai_robot", "rocket", "coding", "creator", "learning", "money", "network", "idea"),
                                description = "Best matching 2D vector animation illustration theme for this scene"
                            )
                        )
                    ),
                    description = "Ordered list of $desiredScenes video scenes summing to $clampedTotal seconds"
                )
            )
        )

        val systemInstruction = """
            You are a professional video director and 2D animation storyboard architect.
            Break the user's script into exactly $desiredScenes ordered visual scenes whose durations sum to $clampedTotal seconds.
            Keep captions crisp and readable on mobile screens.
            For captions and headlines, follow language guidance: ${language.instruction}.
            Pick the best animationTheme from [ai_robot, rocket, coding, creator, learning, money, network, idea] for each scene.
            Always write visualPrompt in vivid English describing cinema-grade composition with NO text inside the image.
        """.trimIndent()

        fun buildStoryboardModel(modelId: String): GenerativeModel = Firebase.ai.generativeModel(
            modelName = modelId,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = storyboardSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = thinkingLevelFor(modelId)
                }
            },
            systemInstruction = content { text(systemInstruction) }
        )

        val prompt = "Create a $clampedTotal-second ($desiredScenes-scene) storyboard from this script:\n\n${script.trim()}"

        var usedFallback = false
        var activeModelId = "gemini-4-hydrogen"
        var promptTokens = 0L
        var candidateTokens = 0L

        suspend fun runStream(model: GenerativeModel): String {
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) sb.append(delta)
                chunk.usageMetadata?.let { meta ->
                    val p = meta.promptTokenCount ?: 0
                    val c = meta.candidatesTokenCount ?: 0
                    if (p > 0) promptTokens = p.toLong()
                    if (c > 0) candidateTokens = c.toLong()
                }
            }
            return sb.toString()
        }

        val rawJson = try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                runStream(buildStoryboardModel("gemini-4-hydrogen"))
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            usedFallback = true
            activeModelId = "gemini-3.5-flash-lite"
            withTimeout(FALLBACK_TIMEOUT_MS) {
                runStream(buildStoryboardModel("gemini-3.5-flash-lite"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            usedFallback = true
            activeModelId = "gemini-3.5-flash-lite"
            withTimeout(FALLBACK_TIMEOUT_MS) {
                runStream(buildStoryboardModel("gemini-3.5-flash-lite"))
            }
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("Storyboard generator returned an empty response.")
        }

        val root = JSONObject(rawJson)
        val title = root.optString("title", "SVD AI Video").ifBlank { "SVD AI Video" }
        val scenesJson = root.getJSONArray("scenes")
        if (scenesJson.length() == 0) {
            throw IllegalStateException("Storyboard returned zero scenes.")
        }

        val fallbackThemes = listOf("ai_robot", "idea", "rocket", "creator", "learning", "network")
        val rawScenes = (0 until scenesJson.length()).map { idx ->
            val obj = scenesJson.getJSONObject(idx)
            VideoSceneSpec(
                sceneNumber = obj.optInt("sceneNumber", idx + 1),
                durationSeconds = obj.optInt("durationSeconds", (clampedTotal / scenesJson.length()).coerceAtLeast(3)).coerceAtLeast(3),
                headline = obj.optString("headline", "Scene ${idx + 1}"),
                captionText = obj.optString("captionText", script.take(120)),
                visualPrompt = obj.optString("visualPrompt", "Cinematic futuristic technology scene, volumetric lighting"),
                accentHex = obj.optString("accentHex", "#38BDF8").takeIf { it.startsWith("#") && (it.length == 7 || it.length == 9) } ?: "#38BDF8",
                animationTheme = obj.optString("animationTheme", fallbackThemes[idx % fallbackThemes.size]).ifBlank { fallbackThemes[idx % fallbackThemes.size] }
            )
        }

        // Normalize scene durations to match clampedTotal exactly
        val normalizedDurations = rawScenes.map { it.durationSeconds }.toMutableList()
        var currentSum = normalizedDurations.sum()
        if (currentSum != clampedTotal && normalizedDurations.isNotEmpty()) {
            val scale = clampedTotal.toFloat() / currentSum.coerceAtLeast(1).toFloat()
            for (i in normalizedDurations.indices) {
                normalizedDurations[i] = (normalizedDurations[i] * scale).toInt().coerceAtLeast(3)
            }
            currentSum = normalizedDurations.sum()
            val diff = clampedTotal - currentSum
            val lastIdx = normalizedDurations.lastIndex
            normalizedDurations[lastIdx] = (normalizedDurations[lastIdx] + diff).coerceAtLeast(3)
        }

        val finalScenes = rawScenes.mapIndexed { idx, spec ->
            spec.copy(sceneNumber = idx + 1, durationSeconds = normalizedDurations[idx])
        }
        val finalDuration = finalScenes.sumOf { it.durationSeconds }.coerceIn(10, 60)

        val storyboard = VideoStoryboard(
            title = title,
            totalDurationSeconds = finalDuration,
            scenes = finalScenes
        )

        val finalIn = if (promptTokens > 0L) promptTokens else estimateTokenCount(prompt)
        val finalOut = if (candidateTokens > 0L) candidateTokens else estimateTokenCount(rawJson)
        val aiMeta = AiGenerationResult(
            text = rawJson,
            providerId = AiProviderId.GEMINI.id,
            modelId = activeModelId,
            inputTokens = finalIn,
            outputTokens = finalOut,
            estimatedCostUsd = AiModelCatalog.estimateCostUsd(activeModelId, finalIn, finalOut),
            usedFallback = usedFallback,
            tokenCountsEstimated = promptTokens == 0L && candidateTokens == 0L
        )

        return storyboard to aiMeta
    }

    suspend fun generateSceneImage(
        visualPrompt: String,
        aspectRatio: VideoAspectRatio
    ): Bitmap {
        val sdkAspect = when (aspectRatio) {
            VideoAspectRatio.LANDSCAPE_16_9 -> AspectRatio.LANDSCAPE_16x9
            VideoAspectRatio.PORTRAIT_9_16 -> AspectRatio.PORTRAIT_9x16
        }

        val config = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            imageConfig = ImageConfig.builder()
                .setAspectRatio(sdkAspect)
                .setImageSize(ImageSize.SIZE_1K)
                .build()
        }

        val imageModel = Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = config
        )

        val safePrompt = "$visualPrompt. Ultra crisp cinematic frame, rich lighting, no text, no watermarks."
        val response = withTimeout(60_000L) {
            imageModel.generateContent(safePrompt)
        }

        val bitmap = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()?.image

        return bitmap ?: throw IllegalStateException(
            "Gemini Nano Banana 2.1 returned no image. Note: AI image generation requires Firebase Blaze billing."
        )
    }
}
