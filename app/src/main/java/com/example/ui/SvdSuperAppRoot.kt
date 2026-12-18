package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ai.AiProviderId
import com.example.auth.signOut
import com.example.data.model.Conversation
import com.example.ui.components.ApkDownloadDialog
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.ChatWorkspaceScreen
import com.example.ui.screens.ModulesHubScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.screens.TokenDashboardScreen
import com.example.ui.screens.VideoStudioScreen
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SvdSuperAppRoot(
    viewModel: SvdAppViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    val destination by viewModel.selectedDestination.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val selectedModule by viewModel.selectedModule.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val vaultState by viewModel.vaultState.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val streamingText by viewModel.streamingText.collectAsStateWithLifecycle()
    val activeAttachment by viewModel.activeAttachment.collectAsStateWithLifecycle()
    val tokenSummary by viewModel.tokenSummary.collectAsStateWithLifecycle()
    val tokenLogs by viewModel.tokenLogs.collectAsStateWithLifecycle()
    val errorLogs by viewModel.errorLogs.collectAsStateWithLifecycle()
    val isAdmin by viewModel.isAdmin.collectAsStateWithLifecycle()
    val adminConfig by viewModel.adminConfig.collectAsStateWithLifecycle()
    val adminUsers by viewModel.adminUsers.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val providerStatuses by viewModel.providerStatuses.collectAsStateWithLifecycle()
    val testingProvider by viewModel.testingProvider.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    // Script-to-Video Studio states
    val videoScriptText by viewModel.videoScriptText.collectAsStateWithLifecycle()
    val videoDurationSeconds by viewModel.videoDurationSeconds.collectAsStateWithLifecycle()
    val videoAspectRatio by viewModel.videoAspectRatio.collectAsStateWithLifecycle()
    val videoQualityPreset by viewModel.videoQualityPreset.collectAsStateWithLifecycle()
    val videoVisualSource by viewModel.videoVisualSource.collectAsStateWithLifecycle()
    val videoPhotoUris by viewModel.videoPhotoUris.collectAsStateWithLifecycle()
    val isDraftingScript by viewModel.isDraftingScript.collectAsStateWithLifecycle()
    val autoSaveVideoToPhone by viewModel.autoSaveVideoToPhone.collectAsStateWithLifecycle()
    val videoVoiceoverOption by viewModel.videoVoiceoverOption.collectAsStateWithLifecycle()
    val videoRenderState by viewModel.videoRenderState.collectAsStateWithLifecycle()

    var renamingConv by remember { mutableStateOf<Conversation?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingConv by remember { mutableStateOf<Conversation?>(null) }
    var showApkDownloadDialog by remember { mutableStateOf(false) }

    // BackHandler returns from secondary destinations back to ChatWorkspace
    BackHandler(enabled = destination != MainDestination.CHAT) {
        viewModel.navigateTo(MainDestination.CHAT)
    }

    LaunchedEffect(errorMessage) {
        val msg = errorMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearError()
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    val activeProvider = AiProviderId.fromId(vaultState.selectedProviderId)
    val activeModelId = when (activeProvider) {
        AiProviderId.GEMINI -> vaultState.geminiModelId
        AiProviderId.CLAUDE -> vaultState.claudeModelId
        AiProviderId.OPENAI -> vaultState.openaiModelId
        AiProviderId.CUSTOM -> vaultState.customModelId
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(308.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(14.dp)
                ) {
                    // Brand Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_app_icon_src_1797575346411),
                                contentDescription = "SVD AI Super App emblem",
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                            )
                            Column {
                                Text(
                                    text = "SVD AI Super App",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = viewModel.currentUserName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.toggleTheme() },
                            modifier = Modifier.testTag("theme_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (themeMode == AppThemeMode.DARK) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                contentDescription = "Toggle dark or light theme"
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            viewModel.startNewConversation()
                            scope.launch { drawerState.close() }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("new_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AddComment,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("New Conversation")
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Chat History (${conversations.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (conversations.isEmpty()) {
                            item {
                                Text(
                                    text = "Your saved chats will appear here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        } else {
                            items(conversations, key = { it.id }) { conv ->
                                val isSelected = conv.id == activeConversationId && destination == MainDestination.CHAT
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            viewModel.selectConversation(conv)
                                            scope.launch { drawerState.close() }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = conv.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${conv.moduleId} • ${conv.totalTokens} tok",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                renamingConv = conv
                                                renameText = conv.title
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Edit,
                                                contentDescription = "Rename conversation",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { deletingConv = conv }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete conversation",
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showApkDownloadDialog = true
                                scope.launch { drawerState.close() }
                            }
                            .testTag("drawer_download_apk_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Android,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Download Android APK",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    if (isAdmin) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    viewModel.navigateTo(MainDestination.ADMIN)
                                    scope.launch { drawerState.close() }
                                }
                                .testTag("drawer_admin_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AdminPanelSettings,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = "Admin Dashboard",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                scope.launch {
                                    drawerState.close()
                                    signOut(credentialManager, scope)
                                }
                            }
                            .testTag("sign_out_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Logout,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "Sign Out",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("open_drawer_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Menu,
                                contentDescription = "Open navigation sidebar"
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = when (destination) {
                                    MainDestination.CHAT -> "SVD AI Super App"
                                    MainDestination.VIDEO -> "Script-to-Video Studio"
                                    MainDestination.MODULES -> "AI Modules"
                                    MainDestination.PROVIDERS -> "Providers & Vault"
                                    MainDestination.TOKENS -> "Token Management"
                                    MainDestination.ADMIN -> "Admin Panel"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (destination == MainDestination.VIDEO) {
                                    "${videoDurationSeconds}s • ${videoAspectRatio.tag} • ${if (videoQualityPreset.useFullHd) "1080p" else "720p"} MP4"
                                } else {
                                    "${activeProvider.displayName} • ${selectedModule.shortTitle}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showApkDownloadDialog = true },
                            modifier = Modifier.testTag("topbar_download_apk_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Android,
                                contentDescription = "Download Android APK",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (isAdmin) {
                            IconButton(
                                onClick = { viewModel.navigateTo(MainDestination.ADMIN) },
                                modifier = Modifier.testTag("topbar_admin_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AdminPanelSettings,
                                    contentDescription = "Open Admin Dashboard",
                                    tint = if (destination == MainDestination.ADMIN) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        IconButton(
                            onClick = { viewModel.startNewConversation() },
                            modifier = Modifier.testTag("topbar_new_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddComment,
                                contentDescription = "New conversation"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NavigationBarItem(
                        selected = destination == MainDestination.CHAT,
                        onClick = { viewModel.navigateTo(MainDestination.CHAT) },
                        icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Chat") },
                        label = { Text("Chat") }
                    )
                    NavigationBarItem(
                        selected = destination == MainDestination.VIDEO,
                        onClick = { viewModel.navigateTo(MainDestination.VIDEO) },
                        icon = { Icon(Icons.Outlined.MovieCreation, contentDescription = "Script to Video") },
                        label = { Text("Video") }
                    )
                    NavigationBarItem(
                        selected = destination == MainDestination.MODULES,
                        onClick = { viewModel.navigateTo(MainDestination.MODULES) },
                        icon = { Icon(Icons.Outlined.Apps, contentDescription = "12 AI Modules") },
                        label = { Text("Modules") }
                    )
                    NavigationBarItem(
                        selected = destination == MainDestination.PROVIDERS,
                        onClick = { viewModel.navigateTo(MainDestination.PROVIDERS) },
                        icon = { Icon(Icons.Outlined.Hub, contentDescription = "Providers") },
                        label = { Text("Providers") }
                    )
                    NavigationBarItem(
                        selected = destination == MainDestination.TOKENS,
                        onClick = { viewModel.navigateTo(MainDestination.TOKENS) },
                        icon = { Icon(Icons.Outlined.DataUsage, contentDescription = "Tokens") },
                        label = { Text("Tokens") }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(innerPadding)
            ) {
                when (destination) {
                    MainDestination.CHAT -> ChatWorkspaceScreen(
                        module = selectedModule,
                        language = selectedLanguage,
                        vaultState = vaultState,
                        messages = messages,
                        isGenerating = isGenerating,
                        streamingText = streamingText,
                        activeAttachment = activeAttachment,
                        onSendMessage = viewModel::sendMessage,
                        onStopGeneration = viewModel::stopGeneration,
                        onRegenerateLast = viewModel::regenerateLastResponse,
                        onSelectModule = { viewModel.selectModule(it, startFreshChat = false) },
                        onSelectLanguage = viewModel::selectLanguage,
                        onSelectProviderModel = viewModel::selectProviderAndModel,
                        onAttachFileUri = viewModel::attachFile,
                        onClearAttachment = viewModel::clearAttachment,
                        onMakeVideoFromResponse = viewModel::openScriptInVideoStudio,
                        onDownloadResponse = { text ->
                            viewModel.downloadChatTextToPhone(context, text, selectedModule.shortTitle)
                        },
                        onSpeakResponse = { text ->
                            viewModel.previewScriptVoice(context, text)
                        }
                    )
                    MainDestination.VIDEO -> VideoStudioScreen(
                        scriptText = videoScriptText,
                        durationSeconds = videoDurationSeconds,
                        aspectRatio = videoAspectRatio,
                        qualityPreset = videoQualityPreset,
                        visualSource = videoVisualSource,
                        selectedPhotos = videoPhotoUris,
                        isDraftingScript = isDraftingScript,
                        autoSaveToPhone = autoSaveVideoToPhone,
                        voiceoverOption = videoVoiceoverOption,
                        renderState = videoRenderState,
                        onScriptChange = viewModel::updateVideoScript,
                        onDurationChange = viewModel::updateVideoDuration,
                        onAspectRatioChange = viewModel::updateVideoAspectRatio,
                        onQualityChange = viewModel::updateVideoQuality,
                        onVisualSourceChange = viewModel::updateVideoVisualSource,
                        onPhotosSelected = viewModel::setVideoPhotoUris,
                        onAutoSaveChange = viewModel::setAutoSaveVideoToPhone,
                        onVoiceoverOptionChange = viewModel::updateVideoVoiceoverOption,
                        onPreviewVoice = { viewModel.previewScriptVoice(context, videoScriptText) },
                        onStopVoice = viewModel::stopVoicePreview,
                        onAiDraftScript = viewModel::aiDraftVideoScript,
                        onGenerateVideo = { viewModel.generateVideoFromScript(context) },
                        onCancelRender = viewModel::cancelVideoRender,
                        onSaveToGallery = { viewModel.saveReadyVideoToGallery(context) },
                        onDownloadToDownloads = { viewModel.downloadReadyVideoToDownloads(context) },
                        onExportToUri = { uri -> viewModel.exportReadyVideoToUri(context, uri) },
                        onOpenApkDownload = { showApkDownloadDialog = true }
                    )
                    MainDestination.MODULES -> ModulesHubScreen(
                        activeModuleId = selectedModule.id,
                        activeProvider = activeProvider,
                        activeModelId = activeModelId,
                        vaultState = vaultState,
                        onSelectModule = { viewModel.selectModule(it, startFreshChat = true) }
                    )
                    MainDestination.PROVIDERS -> ProvidersScreen(
                        vaultState = vaultState,
                        providerStatuses = providerStatuses,
                        testingProvider = testingProvider,
                        onSaveConfig = viewModel::saveProviderConfig,
                        onTestConnection = viewModel::testProviderConnection,
                        onSelectActive = viewModel::selectProviderAndModel,
                        onToggleAutoFallback = viewModel::setAutoFallback
                    )
                    MainDestination.TOKENS -> TokenDashboardScreen(
                        summary = tokenSummary,
                        recentLogs = tokenLogs
                    )
                    MainDestination.ADMIN -> AdminDashboardScreen(
                        adminEmail = viewModel.currentUserEmail,
                        adminConfig = adminConfig,
                        users = adminUsers,
                        errorLogs = errorLogs,
                        tokenSummary = tokenSummary,
                        onSaveConfig = viewModel::saveAdminSettings
                    )
                }
            }
        }
    }

    if (renamingConv != null) {
        AlertDialog(
            onDismissRequest = { renamingConv = null },
            title = { Text("Rename Conversation") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        renamingConv?.let { viewModel.renameConversation(it.id, renameText) }
                        renamingConv = null
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingConv = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (deletingConv != null) {
        AlertDialog(
            onDismissRequest = { deletingConv = null },
            title = { Text("Delete Conversation?") },
            text = {
                Text("This permanently removes '${deletingConv?.title}' and its messages from your history.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        deletingConv?.let { viewModel.deleteConversation(it.id) }
                        deletingConv = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingConv = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showApkDownloadDialog) {
        ApkDownloadDialog(
            onDismiss = { showApkDownloadDialog = false },
            onStatusMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            }
        )
    }
}
