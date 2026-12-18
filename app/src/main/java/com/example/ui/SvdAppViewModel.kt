package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiModuleSpec
import com.example.ai.AiModulesCatalog
import com.example.ai.AiProviderId
import com.example.ai.AiRouterRepository
import com.example.ai.PreferredLanguage
import com.example.ai.ProviderStatusResult
import com.example.data.local.ProviderVault
import com.example.data.local.ProviderVaultState
import com.example.data.model.AdminConfig
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.DEFAULT_DAILY_TOKEN_LIMIT
import com.example.data.model.ErrorLog
import com.example.data.model.TARGET_TEN_BILLION_TOKENS
import com.example.data.model.TokenLog
import com.example.data.model.UserProfile
import com.example.data.repository.FirestoreRepository
import com.example.ui.theme.AppThemeMode
import com.example.util.FileAttachmentHelper
import com.example.util.UploadedAttachment
import com.example.video.Mp4VideoRenderer
import com.example.video.VideoAspectRatio
import com.example.video.VideoQualityPreset
import com.example.video.VideoRenderState
import com.example.video.VideoVisualSource
import com.example.video.VoiceoverAudioEngine
import com.example.video.VoiceoverLanguageOption
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TokenAnalyticsSummary(
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val todayTokens: Long = 0L,
    val monthTokens: Long = 0L,
    val dailyLimit: Long = DEFAULT_DAILY_TOKEN_LIMIT,
    val monthlyTarget: Long = TARGET_TEN_BILLION_TOKENS,
    val estimatedCostUsd: Double = 0.0,
    val providerUsage: Map<String, Long> = emptyMap(),
    val modelUsage: Map<String, Long> = emptyMap(),
    val requestCount: Int = 0,
    val fallbackCount: Int = 0
) {
    val totalTokens: Long get() = totalInputTokens + totalOutputTokens
    val dailyUsageRatio: Float get() = if (dailyLimit > 0) (todayTokens.toFloat() / dailyLimit).coerceIn(0f, 1f) else 0f
    val nearDailyLimit: Boolean get() = dailyLimit > 0 && todayTokens >= (dailyLimit * 0.8).toLong()
    val overDailyLimit: Boolean get() = dailyLimit > 0 && todayTokens >= dailyLimit
}

enum class MainDestination {
    CHAT,
    VIDEO,
    MODULES,
    PROVIDERS,
    TOKENS,
    ADMIN
}

@OptIn(ExperimentalCoroutinesApi::class)
class SvdAppViewModel(
    private val firestoreRepository: FirestoreRepository,
    private val aiRouter: AiRouterRepository,
    private val providerVault: ProviderVault,
    val currentUserId: String,
    val currentUserEmail: String,
    val currentUserName: String
) : ViewModel() {

    companion object {
        private const val TAG = "SvdAppViewModel"
        private const val STOP_TIMEOUT_MS = 5000L
    }

    private val _selectedDestination = MutableStateFlow(MainDestination.CHAT)
    val selectedDestination: StateFlow<MainDestination> = _selectedDestination.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _selectedModule = MutableStateFlow(AiModulesCatalog.allModules.first())
    val selectedModule: StateFlow<AiModuleSpec> = _selectedModule.asStateFlow()

    private val _selectedLanguage = MutableStateFlow(PreferredLanguage.AUTO)
    val selectedLanguage: StateFlow<PreferredLanguage> = _selectedLanguage.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _activeAttachment = MutableStateFlow<UploadedAttachment?>(null)
    val activeAttachment: StateFlow<UploadedAttachment?> = _activeAttachment.asStateFlow()

    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    private val _providerStatuses = MutableStateFlow<Map<AiProviderId, ProviderStatusResult>>(emptyMap())
    val providerStatuses: StateFlow<Map<AiProviderId, ProviderStatusResult>> = _providerStatuses.asStateFlow()

    private val _testingProvider = MutableStateFlow<AiProviderId?>(null)
    val testingProvider: StateFlow<AiProviderId?> = _testingProvider.asStateFlow()

    // Script-to-Video Studio states
    private val _videoScriptText = MutableStateFlow("")
    val videoScriptText: StateFlow<String> = _videoScriptText.asStateFlow()

    private val _videoDurationSeconds = MutableStateFlow(30)
    val videoDurationSeconds: StateFlow<Int> = _videoDurationSeconds.asStateFlow()

    private val _videoAspectRatio = MutableStateFlow(VideoAspectRatio.PORTRAIT_9_16)
    val videoAspectRatio: StateFlow<VideoAspectRatio> = _videoAspectRatio.asStateFlow()

    private val _videoQualityPreset = MutableStateFlow(VideoQualityPreset.BEST_1080P)
    val videoQualityPreset: StateFlow<VideoQualityPreset> = _videoQualityPreset.asStateFlow()

    private val _videoVisualSource = MutableStateFlow(VideoVisualSource.ANIMATION_2D)
    val videoVisualSource: StateFlow<VideoVisualSource> = _videoVisualSource.asStateFlow()

    private val _videoPhotoUris = MutableStateFlow<List<Uri>>(emptyList())
    val videoPhotoUris: StateFlow<List<Uri>> = _videoPhotoUris.asStateFlow()

    private val _isDraftingScript = MutableStateFlow(false)
    val isDraftingScript: StateFlow<Boolean> = _isDraftingScript.asStateFlow()

    private val _autoSaveVideoToPhone = MutableStateFlow(true)
    val autoSaveVideoToPhone: StateFlow<Boolean> = _autoSaveVideoToPhone.asStateFlow()

    private val _videoVoiceoverOption = MutableStateFlow(VoiceoverLanguageOption.AUTO)
    val videoVoiceoverOption: StateFlow<VoiceoverLanguageOption> = _videoVoiceoverOption.asStateFlow()

    private val _videoRenderState = MutableStateFlow<VideoRenderState>(VideoRenderState.Idle)
    val videoRenderState: StateFlow<VideoRenderState> = _videoRenderState.asStateFlow()

    private var generationJob: Job? = null
    private var videoRenderJob: Job? = null

    val vaultState: StateFlow<ProviderVaultState> = providerVault.stateFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ProviderVaultState())

    val userProfile: StateFlow<UserProfile?> = firestoreRepository.observeUserProfile(currentUserId)
        .catch { err ->
            handleStreamError("profile", err)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val themeMode: StateFlow<AppThemeMode> = userProfile
        .map { AppThemeMode.fromString(it?.preferredTheme) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), AppThemeMode.DARK)

    val conversations: StateFlow<List<Conversation>> = firestoreRepository.observeConversations(currentUserId)
        .catch { err ->
            handleStreamError("conversations", err)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val messages: StateFlow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf(emptyList())
            } else {
                firestoreRepository.observeMessages(currentUserId, convId)
                    .catch { err ->
                        handleStreamError("messages", err)
                        emit(emptyList())
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val tokenLogs: StateFlow<List<TokenLog>> = firestoreRepository.observeTokenLogs(currentUserId)
        .catch { err ->
            handleStreamError("token logs", err)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val errorLogs: StateFlow<List<ErrorLog>> = firestoreRepository.observeErrorLogs(currentUserId)
        .catch { err ->
            handleStreamError("error logs", err)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val adminConfig: StateFlow<AdminConfig?> = _isAdmin
        .flatMapLatest { admin ->
            if (!admin) flowOf(null)
            else firestoreRepository.observeAdminConfig()
                .catch { err ->
                    handleStreamError("admin config", err)
                    emit(null)
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val adminUsers: StateFlow<List<UserProfile>> = _isAdmin
        .flatMapLatest { admin ->
            if (!admin) flowOf(emptyList())
            else firestoreRepository.observeAllUsersForAdmin()
                .catch { err ->
                    handleStreamError("admin users", err)
                    emit(emptyList())
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val tokenSummary: StateFlow<TokenAnalyticsSummary> = combine(tokenLogs, userProfile) { logs, profile ->
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val month = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
        var inSum = 0L
        var outSum = 0L
        var todaySum = 0L
        var monthSum = 0L
        var costSum = 0.0
        var fallbacks = 0
        val byProvider = mutableMapOf<String, Long>()
        val byModel = mutableMapOf<String, Long>()

        logs.forEach { log ->
            val tot = log.inputTokens + log.outputTokens
            inSum += log.inputTokens
            outSum += log.outputTokens
            costSum += log.estimatedCostUsd
            if (log.dayKey == today) todaySum += tot
            if (log.monthKey == month) monthSum += tot
            if (log.status == "FALLBACK") fallbacks++
            byProvider[log.providerId] = (byProvider[log.providerId] ?: 0L) + tot
            byModel[log.modelId] = (byModel[log.modelId] ?: 0L) + tot
        }

        TokenAnalyticsSummary(
            totalInputTokens = inSum,
            totalOutputTokens = outSum,
            todayTokens = todaySum,
            monthTokens = monthSum,
            dailyLimit = profile?.dailyTokenLimit ?: DEFAULT_DAILY_TOKEN_LIMIT,
            monthlyTarget = profile?.monthlyTargetTokens ?: TARGET_TEN_BILLION_TOKENS,
            estimatedCostUsd = costSum,
            providerUsage = byProvider,
            modelUsage = byModel,
            requestCount = logs.size,
            fallbackCount = fallbacks
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TokenAnalyticsSummary())

    init {
        viewModelScope.launch {
            firestoreRepository.ensureUserProfile(currentUserName, currentUserEmail)
            _isAdmin.value = firestoreRepository.checkIsAdmin()
        }
    }

    private fun handleStreamError(label: String, error: Throwable) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w(TAG, "Error observing $label", root)
        _errorMessage.value = root.localizedMessage ?: "Failed to load $label"
    }

    fun navigateTo(destination: MainDestination) {
        if (destination == MainDestination.ADMIN && !_isAdmin.value) {
            _errorMessage.value = "Admin dashboard is restricted to authorized administrators."
            return
        }
        _selectedDestination.value = destination
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun toggleTheme() {
        val next = if (themeMode.value == AppThemeMode.DARK) "LIGHT" else "DARK"
        viewModelScope.launch {
            firestoreRepository.updateThemePreference(next)
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to save theme" }
        }
    }

    fun selectLanguage(language: PreferredLanguage) {
        _selectedLanguage.value = language
    }

    fun selectModule(module: AiModuleSpec, startFreshChat: Boolean = false) {
        _selectedModule.value = module
        if (startFreshChat) {
            _activeConversationId.value = null
        }
        _selectedDestination.value = MainDestination.CHAT
    }

    fun startNewConversation(moduleId: String = _selectedModule.value.id) {
        generationJob?.cancel()
        _isGenerating.value = false
        _streamingText.value = ""
        _activeAttachment.value = null
        _selectedModule.value = AiModulesCatalog.findById(moduleId)
        _activeConversationId.value = null
        _selectedDestination.value = MainDestination.CHAT
    }

    fun selectConversation(conversation: Conversation) {
        generationJob?.cancel()
        _isGenerating.value = false
        _streamingText.value = ""
        _activeAttachment.value = null
        _activeConversationId.value = conversation.id
        _selectedModule.value = AiModulesCatalog.findById(conversation.moduleId)
        _selectedDestination.value = MainDestination.CHAT
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        viewModelScope.launch {
            firestoreRepository.renameConversation(conversationId, newTitle)
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Rename failed" }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                _activeConversationId.value = null
            }
            firestoreRepository.deleteConversation(conversationId)
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Delete failed" }
        }
    }

    fun attachFile(context: Context, uri: Uri) {
        viewModelScope.launch {
            FileAttachmentHelper.loadFromUri(context, uri)
                .onSuccess { attachment ->
                    _activeAttachment.value = attachment
                    _statusBanner.value = "Attached ${attachment.fileName}"
                }
                .onFailure { err ->
                    _errorMessage.value = err.localizedMessage ?: "Unsupported or unreadable file"
                }
        }
    }

    fun clearAttachment() {
        _activeAttachment.value = null
    }

    fun selectProviderAndModel(provider: AiProviderId, modelId: String) {
        viewModelScope.launch {
            providerVault.setSelectedProviderAndModel(provider.id, modelId)
        }
    }

    fun saveProviderConfig(
        provider: AiProviderId,
        apiKey: String? = null,
        baseUrl: String? = null,
        modelId: String? = null
    ) {
        viewModelScope.launch {
            providerVault.saveProviderConfig(provider.id, apiKey, baseUrl, modelId)
            _statusBanner.value = "${provider.displayName} configuration saved securely."
        }
    }

    fun setAutoFallback(enabled: Boolean) {
        viewModelScope.launch {
            providerVault.setAutoFallback(enabled)
        }
    }

    fun testProviderConnection(provider: AiProviderId) {
        viewModelScope.launch {
            _testingProvider.value = provider
            try {
                val vault = providerVault.getSnapshot()
                val result = aiRouter.testConnection(provider, vault)
                _providerStatuses.value = _providerStatuses.value + (provider to result)
                if (!result.connected) {
                    firestoreRepository.logError(
                        providerId = provider.id,
                        modelId = activeModelFor(provider, vault),
                        errorCode = "CONNECTION_TEST_FAILED",
                        message = result.message
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _testingProvider.value = null
            }
        }
    }

    private fun activeModelFor(provider: AiProviderId, vault: ProviderVaultState): String = when (provider) {
        AiProviderId.GEMINI -> vault.geminiModelId
        AiProviderId.CLAUDE -> vault.claudeModelId
        AiProviderId.OPENAI -> vault.openaiModelId
        AiProviderId.CUSTOM -> vault.customModelId
    }

    fun sendMessage(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        val attachment = _activeAttachment.value
        if (prompt.isBlank() && attachment == null) return
        if (_isGenerating.value) return

        val summary = tokenSummary.value
        if (summary.overDailyLimit) {
            _errorMessage.value =
                "Daily safety quota reached (${summary.todayTokens} / ${summary.dailyLimit} tokens). Adjust quota or wait until tomorrow."
            return
        }

        val effectiveUserPrompt = prompt.ifBlank {
            "Analyze the attached file (${attachment?.fileName ?: "attachment"})."
        }

        generationJob = viewModelScope.launch {
            val vault = providerVault.getSnapshot()
            val provider = AiProviderId.fromId(vault.selectedProviderId)
            val modelId = activeModelFor(provider, vault)
            val module = _selectedModule.value
            val language = _selectedLanguage.value
            val currentHistory = messages.value

            _isGenerating.value = true
            _streamingText.value = ""
            _errorMessage.value = null

            // 1. Ensure conversation exists in Firestore
            var convId = _activeConversationId.value
            val isNewConv = convId.isNullOrBlank()
            if (isNewConv) {
                val initialTitle = effectiveUserPrompt.replace("\n", " ").take(48).ifBlank { module.shortTitle }
                val createRes = firestoreRepository.createConversation(
                    title = initialTitle,
                    moduleId = module.id,
                    providerId = provider.id,
                    modelId = modelId
                )
                convId = createRes.getOrElse { err ->
                    _isGenerating.value = false
                    _errorMessage.value = err.localizedMessage ?: "Failed to create conversation"
                    return@launch
                }
                _activeConversationId.value = convId
            }

            val targetConvId = convId!!

            // 2. Persist user message
            firestoreRepository.addMessage(
                conversationId = targetConvId,
                role = "USER",
                content = effectiveUserPrompt,
                providerId = provider.id,
                modelId = modelId,
                attachmentName = attachment?.fileName,
                attachmentMime = attachment?.mimeType
            )
            _activeAttachment.value = null

            try {
                // 3. Stream response from AI Router
                val result = aiRouter.generateStreaming(
                    provider = provider,
                    modelId = modelId,
                    module = module,
                    language = language,
                    history = currentHistory,
                    userPrompt = effectiveUserPrompt,
                    attachment = attachment,
                    vault = vault,
                    autoFallbackEnabled = vault.autoFallbackEnabled,
                    onChunk = { accumulated ->
                        _streamingText.value = accumulated
                    }
                )

                // 4. Persist assistant message + token ledger + conversation summary
                firestoreRepository.addMessage(
                    conversationId = targetConvId,
                    role = "ASSISTANT",
                    content = result.text,
                    providerId = result.providerId,
                    modelId = result.modelId,
                    inputTokens = result.inputTokens,
                    outputTokens = result.outputTokens,
                    errorFlag = false
                )

                val statusStr = if (result.usedFallback) "FALLBACK" else "SUCCESS"
                firestoreRepository.logTokenUsage(
                    providerId = result.providerId,
                    modelId = result.modelId,
                    moduleId = module.id,
                    inputTokens = result.inputTokens,
                    outputTokens = result.outputTokens,
                    estimatedCostUsd = result.estimatedCostUsd,
                    status = statusStr
                )

                firestoreRepository.updateConversationMeta(
                    conversationId = targetConvId,
                    preview = result.text,
                    moduleId = module.id,
                    providerId = result.providerId,
                    modelId = result.modelId,
                    addedMessages = 2L,
                    addedTokens = result.inputTokens + result.outputTokens
                )

                if (result.usedFallback) {
                    _statusBanner.value = "Fallback used: ${result.modelId} completed the request."
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                val msg = "Request timed out. Please try again or switch to Gemini 3.5 Flash-Lite."
                _errorMessage.value = msg
                recordError(targetConvId, provider.id, modelId, "TIMEOUT", msg)
            } catch (e: CancellationException) {
                val partial = _streamingText.value.trim()
                if (partial.isNotBlank()) {
                    firestoreRepository.addMessage(
                        conversationId = targetConvId,
                        role = "ASSISTANT",
                        content = "$partial\n\n*(Generation stopped)*",
                        providerId = provider.id,
                        modelId = modelId
                    )
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI generation failed", e)
                val msg = e.localizedMessage ?: "Generation failed."
                _errorMessage.value = msg
                recordError(targetConvId, provider.id, modelId, "GENERATION_ERROR", msg)
            } finally {
                _isGenerating.value = false
                _streamingText.value = ""
            }
        }
    }

    private suspend fun recordError(
        conversationId: String,
        providerId: String,
        modelId: String,
        code: String,
        message: String
    ) {
        firestoreRepository.addMessage(
            conversationId = conversationId,
            role = "ASSISTANT",
            content = "Error: $message",
            providerId = providerId,
            modelId = modelId,
            errorFlag = true
        )
        firestoreRepository.logError(providerId, modelId, code, message)
    }

    fun stopGeneration() {
        generationJob?.cancel()
        _isGenerating.value = false
    }

    fun regenerateLastResponse() {
        if (_isGenerating.value) return
        val convId = _activeConversationId.value ?: return
        val currentMsgs = messages.value
        val lastUserMsg = currentMsgs.lastOrNull { it.role == "USER" } ?: return
        val lastAssistantMsg = currentMsgs.lastOrNull()
        viewModelScope.launch {
            if (lastAssistantMsg != null && lastAssistantMsg.role == "ASSISTANT") {
                firestoreRepository.deleteMessage(convId, lastAssistantMsg.id)
            }
            sendMessage(lastUserMsg.content)
        }
    }

    fun saveAdminSettings(config: AdminConfig) {
        if (!_isAdmin.value) return
        viewModelScope.launch {
            firestoreRepository.saveAdminConfig(config)
                .onSuccess { _statusBanner.value = "Admin configuration deployed to Firestore." }
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to save admin config" }
        }
    }

    // --- Script-to-Video Studio Actions ---

    fun updateVideoScript(text: String) {
        _videoScriptText.value = text
    }

    fun updateVideoDuration(seconds: Int) {
        _videoDurationSeconds.value = seconds.coerceIn(10, 60)
    }

    fun updateVideoAspectRatio(ratio: VideoAspectRatio) {
        _videoAspectRatio.value = ratio
    }

    fun updateVideoQuality(quality: VideoQualityPreset) {
        _videoQualityPreset.value = quality
    }

    fun updateVideoVisualSource(source: VideoVisualSource) {
        _videoVisualSource.value = source
    }

    fun setVideoPhotoUris(uris: List<Uri>) {
        _videoPhotoUris.value = uris.take(10)
    }

    fun setAutoSaveVideoToPhone(enabled: Boolean) {
        _autoSaveVideoToPhone.value = enabled
    }

    fun updateVideoVoiceoverOption(option: VoiceoverLanguageOption) {
        _videoVoiceoverOption.value = option
    }

    fun previewScriptVoice(context: Context, text: String) {
        if (text.isBlank()) {
            _errorMessage.value = "Write or generate a script first to listen."
            return
        }
        val opt = _videoVoiceoverOption.value
        val activeOpt = if (opt == VoiceoverLanguageOption.OFF) VoiceoverLanguageOption.AUTO else opt
        VoiceoverAudioEngine.speakPreview(context, text, activeOpt, _selectedLanguage.value)
        _statusBanner.value = "Playing voiceover preview..."
    }

    fun stopVoicePreview() {
        VoiceoverAudioEngine.stopPreview()
    }

    fun openScriptInVideoStudio(scriptText: String) {
        _videoScriptText.value = scriptText
        _selectedDestination.value = MainDestination.VIDEO
    }

    fun aiDraftVideoScript(topic: String) {
        val cleanTopic = topic.trim()
        if (cleanTopic.isBlank() || _isDraftingScript.value) return
        viewModelScope.launch {
            _isDraftingScript.value = true
            try {
                val res = aiRouter.writeVideoScript(
                    topic = cleanTopic,
                    durationSeconds = _videoDurationSeconds.value,
                    language = _selectedLanguage.value
                )
                _videoScriptText.value = res.text
                firestoreRepository.logTokenUsage(
                    providerId = res.providerId,
                    modelId = res.modelId,
                    moduleId = "script_to_video",
                    inputTokens = res.inputTokens,
                    outputTokens = res.outputTokens,
                    estimatedCostUsd = res.estimatedCostUsd,
                    status = if (res.usedFallback) "FALLBACK" else "SUCCESS"
                )
                _statusBanner.value = "Video script drafted (${_videoDurationSeconds.value}s)."
            } catch (e: TimeoutCancellationException) {
                _errorMessage.value = "Script writer timed out. Please try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI script draft failed", e)
                _errorMessage.value = e.localizedMessage ?: "Failed to draft script."
            } finally {
                _isDraftingScript.value = false
            }
        }
    }

    fun generateVideoFromScript(context: Context) {
        val script = _videoScriptText.value.trim()
        if (script.isBlank()) {
            _errorMessage.value = "Please enter or draft a script first."
            return
        }
        if (videoRenderJob?.isActive == true) return

        val visualSource = _videoVisualSource.value
        val photoUris = _videoPhotoUris.value
        if (visualSource == VideoVisualSource.USER_PHOTOS && photoUris.isEmpty()) {
            _errorMessage.value = "Please select at least 1 photo for Your Photos mode."
            return
        }

        val summary = tokenSummary.value
        if (summary.overDailyLimit) {
            _errorMessage.value = "Daily token safety quota reached (${summary.todayTokens} / ${summary.dailyLimit})."
            return
        }

        val appContext = context.applicationContext
        val targetDuration = _videoDurationSeconds.value.coerceIn(10, 60)
        val aspectRatio = _videoAspectRatio.value
        val quality = _videoQualityPreset.value
        val language = _selectedLanguage.value

        videoRenderJob = viewModelScope.launch {
            val allocatedBitmaps = mutableListOf<Bitmap>()
            val renderStartMs = SystemClock.elapsedRealtime()
            val initialTotalEta = when (visualSource) {
                VideoVisualSource.AI_IMAGES -> targetDuration * 3
                VideoVisualSource.ANIMATION_2D -> if (quality.useFullHd) targetDuration else (targetDuration * 0.6f).toInt().coerceAtLeast(10)
                else -> (targetDuration * 0.8f).toInt().coerceAtLeast(8)
            }

            val tickerJob = launch {
                while (isActive) {
                    delay(1000L)
                    val elapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt().coerceAtLeast(0)
                    _videoRenderState.update { curr ->
                        when (curr) {
                            is VideoRenderState.GeneratingStoryboard -> curr.copy(
                                elapsedSeconds = elapsed,
                                estimatedRemainingSeconds = (initialTotalEta - elapsed).coerceAtLeast(3)
                            )
                            is VideoRenderState.GeneratingVisuals -> curr.copy(
                                elapsedSeconds = elapsed,
                                estimatedRemainingSeconds = (curr.estimatedRemainingSeconds - 1).coerceAtLeast(2)
                            )
                            is VideoRenderState.EncodingMp4 -> curr.copy(
                                elapsedSeconds = elapsed,
                                estimatedRemainingSeconds = (curr.estimatedRemainingSeconds - 1).coerceAtLeast(1)
                            )
                            else -> curr
                        }
                    }
                }
            }

            try {
                _videoRenderState.value = VideoRenderState.GeneratingStoryboard(
                    message = "Designing ${targetDuration}s ${aspectRatio.tag} storyboard with Gemini...",
                    elapsedSeconds = 0,
                    estimatedRemainingSeconds = initialTotalEta
                )

                val (baseStoryboard, sbMeta) = aiRouter.generateVideoStoryboard(
                    script = script,
                    targetDurationSeconds = targetDuration,
                    language = language
                )

                firestoreRepository.logTokenUsage(
                    providerId = sbMeta.providerId,
                    modelId = sbMeta.modelId,
                    moduleId = "video_storyboard",
                    inputTokens = sbMeta.inputTokens,
                    outputTokens = sbMeta.outputTokens,
                    estimatedCostUsd = sbMeta.estimatedCostUsd,
                    status = if (sbMeta.usedFallback) "FALLBACK" else "SUCCESS"
                )

                val enrichedScenes = when (visualSource) {
                    VideoVisualSource.ANIMATION_2D, VideoVisualSource.KINETIC_SCRIPT -> baseStoryboard.scenes
                    VideoVisualSource.AI_IMAGES -> {
                        val total = baseStoryboard.scenes.size
                        baseStoryboard.scenes.mapIndexed { idx, scene ->
                            val elapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt()
                            val remScenes = (total - idx).coerceAtLeast(1)
                            _videoRenderState.value = VideoRenderState.GeneratingVisuals(
                                currentScene = idx + 1,
                                totalScenes = total,
                                elapsedSeconds = elapsed,
                                estimatedRemainingSeconds = remScenes * 20 + (targetDuration * 0.7f).toInt()
                            )
                            val bmp = aiRouter.generateSceneImage(scene.visualPrompt, aspectRatio)
                            allocatedBitmaps.add(bmp)
                            scene.copy(bitmap = bmp)
                        }
                    }
                    VideoVisualSource.USER_PHOTOS -> {
                        val total = baseStoryboard.scenes.size
                        baseStoryboard.scenes.mapIndexed { idx, scene ->
                            val elapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt()
                            _videoRenderState.value = VideoRenderState.GeneratingVisuals(
                                currentScene = idx + 1,
                                totalScenes = total,
                                elapsedSeconds = elapsed,
                                estimatedRemainingSeconds = (targetDuration * 0.7f).toInt().coerceAtLeast(5)
                            )
                            val uri = photoUris[idx % photoUris.size]
                            val bmp = decodeSampledBitmap(appContext, uri, maxDim = if (quality.useFullHd) 1920 else 1280)
                                ?: throw IllegalStateException("Could not decode selected photo #${(idx % photoUris.size) + 1}")
                            allocatedBitmaps.add(bmp)
                            scene.copy(bitmap = bmp)
                        }
                    }
                }

                val finalStoryboard = baseStoryboard.copy(scenes = enrichedScenes)
                val outW = if (quality.useFullHd) aspectRatio.fullHdWidth else aspectRatio.hdWidth
                val outH = if (quality.useFullHd) aspectRatio.fullHdHeight else aspectRatio.hdHeight

                val preEncodeElapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt()
                _videoRenderState.value = VideoRenderState.EncodingMp4(
                    progress = 0.02f,
                    status = "Starting ${outW}x$outH MP4 hardware encoder...",
                    elapsedSeconds = preEncodeElapsed,
                    estimatedRemainingSeconds = targetDuration.coerceAtLeast(8)
                )

                val videoOnlyFile = Mp4VideoRenderer.renderStoryboardToMp4(
                    context = appContext,
                    storyboard = finalStoryboard,
                    aspectRatio = aspectRatio,
                    quality = quality,
                    visualSource = visualSource,
                    onProgress = { pct, status, etaSec ->
                        val elapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt()
                        _videoRenderState.value = VideoRenderState.EncodingMp4(
                            progress = pct * 0.90f,
                            status = status,
                            elapsedSeconds = elapsed,
                            estimatedRemainingSeconds = (etaSec + 4).coerceAtLeast(2)
                        )
                    }
                )

                // Strip bitmaps from storyboard summary saved in Ready state before recycling them
                val cleanStoryboard = finalStoryboard.copy(
                    scenes = finalStoryboard.scenes.map { it.copy(bitmap = null) }
                )

                // Synthesize Hindi / English Voiceover Audio from script/captions & mux into final MP4
                val voiceOpt = _videoVoiceoverOption.value
                var mp4File = videoOnlyFile
                var hasVoiceover = false
                if (voiceOpt != VoiceoverLanguageOption.OFF) {
                    val vElapsed = ((SystemClock.elapsedRealtime() - renderStartMs) / 1000L).toInt()
                    _videoRenderState.value = VideoRenderState.EncodingMp4(
                        progress = 0.93f,
                        status = "Recording voiceover audio (${voiceOpt.label})...",
                        elapsedSeconds = vElapsed,
                        estimatedRemainingSeconds = 3
                    )
                    val narrationText = cleanStoryboard.scenes.joinToString(". ") { it.captionText }
                        .ifBlank { script }
                    val audioFile = VoiceoverAudioEngine.synthesizeScriptToAacMp4(
                        context = appContext,
                        scriptText = narrationText,
                        option = voiceOpt,
                        fallbackLang = language,
                        maxDurationSeconds = cleanStoryboard.totalDurationSeconds
                    )
                    if (audioFile != null) {
                        val muxedOut = File(
                            videoOnlyFile.parentFile,
                            videoOnlyFile.nameWithoutExtension + "_voiced.mp4"
                        )
                        val muxOk = withContext(Dispatchers.IO) {
                            VoiceoverAudioEngine.muxVideoAndAudioToMp4(videoOnlyFile, audioFile, muxedOut)
                        }
                        runCatching { audioFile.delete() }
                        if (muxOk && muxedOut.exists() && muxedOut.length() > 0L) {
                            runCatching { videoOnlyFile.delete() }
                            mp4File = muxedOut
                            hasVoiceover = true
                        }
                    }
                }

                var autoSavedOk = false
                if (_autoSaveVideoToPhone.value) {
                    val galleryOk = Mp4VideoRenderer.saveMp4ToGallery(
                        appContext,
                        mp4File,
                        cleanStoryboard.title
                    ).isSuccess
                    val downloadsOk = Mp4VideoRenderer.saveMp4ToDownloads(
                        appContext,
                        mp4File,
                        cleanStoryboard.title
                    ).isSuccess
                    autoSavedOk = galleryOk || downloadsOk
                }

                val totalTimeMs = (SystemClock.elapsedRealtime() - renderStartMs).coerceAtLeast(1000L)
                _videoRenderState.value = VideoRenderState.Ready(
                    filePath = mp4File.absolutePath,
                    fileName = mp4File.name,
                    durationSeconds = cleanStoryboard.totalDurationSeconds,
                    width = outW,
                    height = outH,
                    fileSizeBytes = mp4File.length(),
                    storyboard = cleanStoryboard,
                    autoSavedToPhone = autoSavedOk,
                    renderTimeMs = totalTimeMs,
                    hasVoiceoverAudio = hasVoiceover
                )
                val secFmt = String.format(Locale.US, "%.1fs", totalTimeMs / 1000.0)
                _statusBanner.value = when {
                    autoSavedOk && hasVoiceover -> "Video + Voiceover ready in $secFmt & saved to Phone!"
                    autoSavedOk -> "Video ready in $secFmt & saved to Phone Gallery & Downloads!"
                    else -> "Video ready in $secFmt (${cleanStoryboard.totalDurationSeconds}s MP4)!"
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Video generation timed out", e)
                val msg = "Video generation timed out. Try Fast 720p or 2D Animation mode."
                _videoRenderState.value = VideoRenderState.Error(msg)
                firestoreRepository.logError("gemini", "video_studio", "VIDEO_TIMEOUT", msg)
            } catch (e: CancellationException) {
                _videoRenderState.value = VideoRenderState.Idle
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video generation failed", e)
                val msg = e.localizedMessage ?: "Video generation failed."
                _videoRenderState.value = VideoRenderState.Error(msg)
                firestoreRepository.logError("gemini", "video_studio", "VIDEO_ERROR", msg)
            } finally {
                tickerJob.cancel()
                allocatedBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    fun cancelVideoRender() {
        videoRenderJob?.cancel()
        _videoRenderState.value = VideoRenderState.Idle
    }

    fun saveReadyVideoToGallery(context: Context) {
        val state = _videoRenderState.value as? VideoRenderState.Ready ?: return
        val file = File(state.filePath)
        if (!file.exists()) {
            _errorMessage.value = "Rendered MP4 file no longer exists."
            return
        }
        viewModelScope.launch {
            Mp4VideoRenderer.saveMp4ToGallery(context.applicationContext, file, state.storyboard.title)
                .onSuccess {
                    _statusBanner.value = "Saved to Movies/SVD AI gallery!"
                }
                .onFailure { err ->
                    _errorMessage.value = err.localizedMessage ?: "Failed to save to gallery. Try 'Save As MP4'."
                }
        }
    }

    fun downloadReadyVideoToDownloads(context: Context) {
        val state = _videoRenderState.value as? VideoRenderState.Ready ?: return
        val file = File(state.filePath)
        if (!file.exists()) {
            _errorMessage.value = "Rendered MP4 file no longer exists."
            return
        }
        viewModelScope.launch {
            Mp4VideoRenderer.saveMp4ToDownloads(context.applicationContext, file, state.storyboard.title)
                .onSuccess {
                    _statusBanner.value = "Downloaded MP4 directly to Downloads/SVD AI!"
                }
                .onFailure { err ->
                    _errorMessage.value = err.localizedMessage ?: "Direct download failed. Try 'Save As'."
                }
        }
    }

    fun downloadChatTextToPhone(context: Context, text: String, titlePrefix: String = "SVD_AI_Note") {
        if (text.isBlank()) return
        viewModelScope.launch {
            Mp4VideoRenderer.saveTextToDownloads(context.applicationContext, text, titlePrefix)
                .onSuccess { fileName ->
                    _statusBanner.value = "Downloaded $fileName to Downloads/SVD AI!"
                }
                .onFailure { err ->
                    _errorMessage.value = err.localizedMessage ?: "Could not save file to Downloads."
                }
        }
    }

    fun exportReadyVideoToUri(context: Context, destinationUri: Uri) {
        val state = _videoRenderState.value as? VideoRenderState.Ready ?: return
        val file = File(state.filePath)
        if (!file.exists()) {
            _errorMessage.value = "Rendered MP4 file no longer exists."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    file.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Could not open target file.")
            }.onSuccess {
                _statusBanner.value = "MP4 saved successfully!"
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage ?: "Export failed."
            }
        }
    }

    private suspend fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, optsBounds)
                }
                var sample = 1
                while (optsBounds.outWidth / sample > maxDim || optsBounds.outHeight / sample > maxDim) {
                    sample *= 2
                }
                val optsDecode = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, optsDecode)
                }
            }.getOrNull()
        }

    override fun onCleared() {
        super.onCleared()
        VoiceoverAudioEngine.stopPreview()
    }
}
