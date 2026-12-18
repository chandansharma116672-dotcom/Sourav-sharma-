package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai.AiModelCatalog
import com.example.ai.AiProviderId
import com.example.ai.ProviderStatusResult
import com.example.data.local.ProviderVaultState
import com.example.ui.theme.StatusActiveGreen
import com.example.ui.theme.StatusAlertRed
import com.example.ui.theme.StatusWarningAmber

@Composable
fun ProvidersScreen(
    vaultState: ProviderVaultState,
    providerStatuses: Map<AiProviderId, ProviderStatusResult>,
    testingProvider: AiProviderId?,
    onSaveConfig: (AiProviderId, apiKey: String?, baseUrl: String?, modelId: String?) -> Unit,
    onTestConnection: (AiProviderId) -> Unit,
    onSelectActive: (AiProviderId, String) -> Unit,
    onToggleAutoFallback: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "AI Providers & Encrypted Key Vault",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Google Gemini runs free-tier via Firebase AI Logic (no key required). Add your own keys for Claude, OpenAI, or Open-Source endpoints—encrypted locally via Android Keystore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Automatic Model Fallback",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Automatically fails over to Gemini 3.5 Flash-Lite on timeouts, 429 quotas, or 503 overload.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = vaultState.autoFallbackEnabled,
                        onCheckedChange = onToggleAutoFallback,
                        modifier = Modifier.testTag("auto_fallback_switch")
                    )
                }
            }
        }

        // 1. Gemini (Firebase AI Logic)
        item {
            ProviderCard(
                provider = AiProviderId.GEMINI,
                isActive = vaultState.selectedProviderId == AiProviderId.GEMINI.id,
                isConfigured = true,
                statusResult = providerStatuses[AiProviderId.GEMINI],
                isTesting = testingProvider == AiProviderId.GEMINI,
                currentModelId = vaultState.geminiModelId,
                onTestConnection = { onTestConnection(AiProviderId.GEMINI) },
                onUseProvider = { onSelectActive(AiProviderId.GEMINI, vaultState.geminiModelId) }
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AiModelCatalog.modelsFor(AiProviderId.GEMINI).forEach { spec ->
                        val selected = vaultState.geminiModelId == spec.id
                        OutlinedButton(
                            onClick = { onSaveConfig(AiProviderId.GEMINI, null, null, spec.id) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = spec.displayName.removePrefix("Gemini "),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // 2. Anthropic Claude
        item {
            var claudeKeyInput by rememberSaveable(vaultState.claudeApiKey) { mutableStateOf(vaultState.claudeApiKey) }
            var showKey by remember { mutableStateOf(false) }

            ProviderCard(
                provider = AiProviderId.CLAUDE,
                isActive = vaultState.selectedProviderId == AiProviderId.CLAUDE.id,
                isConfigured = vaultState.claudeApiKey.isNotBlank(),
                statusResult = providerStatuses[AiProviderId.CLAUDE],
                isTesting = testingProvider == AiProviderId.CLAUDE,
                currentModelId = vaultState.claudeModelId,
                onTestConnection = { onTestConnection(AiProviderId.CLAUDE) },
                onUseProvider = { onSelectActive(AiProviderId.CLAUDE, vaultState.claudeModelId) }
            ) {
                OutlinedTextField(
                    value = claudeKeyInput,
                    onValueChange = { claudeKeyInput = it },
                    label = { Text("Anthropic API Key (sk-ant-...)") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveConfig(AiProviderId.CLAUDE, claudeKeyInput, null, vaultState.claudeModelId) },
                        modifier = Modifier.testTag("save_claude_button")
                    ) {
                        Text("Save Encrypted Key")
                    }
                    OutlinedButton(
                        onClick = {
                            val nextModel = if (vaultState.claudeModelId.contains("sonnet")) "claude-3-5-haiku-20241022"
                            else "claude-sonnet-4-20250514"
                            onSaveConfig(AiProviderId.CLAUDE, null, null, nextModel)
                        }
                    ) {
                        Text("Switch Model")
                    }
                }
            }
        }

        // 3. OpenAI
        item {
            var openaiKeyInput by rememberSaveable(vaultState.openaiApiKey) { mutableStateOf(vaultState.openaiApiKey) }
            var showKey by remember { mutableStateOf(false) }

            ProviderCard(
                provider = AiProviderId.OPENAI,
                isActive = vaultState.selectedProviderId == AiProviderId.OPENAI.id,
                isConfigured = vaultState.openaiApiKey.isNotBlank(),
                statusResult = providerStatuses[AiProviderId.OPENAI],
                isTesting = testingProvider == AiProviderId.OPENAI,
                currentModelId = vaultState.openaiModelId,
                onTestConnection = { onTestConnection(AiProviderId.OPENAI) },
                onUseProvider = { onSelectActive(AiProviderId.OPENAI, vaultState.openaiModelId) }
            ) {
                OutlinedTextField(
                    value = openaiKeyInput,
                    onValueChange = { openaiKeyInput = it },
                    label = { Text("OpenAI API Key (sk-...)") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSaveConfig(AiProviderId.OPENAI, openaiKeyInput, null, vaultState.openaiModelId) },
                        modifier = Modifier.testTag("save_openai_button")
                    ) {
                        Text("Save Encrypted Key")
                    }
                    OutlinedButton(
                        onClick = {
                            val nextModel = when (vaultState.openaiModelId) {
                                "gpt-4o-mini" -> "gpt-4o"
                                "gpt-4o" -> "o3-mini"
                                else -> "gpt-4o-mini"
                            }
                            onSaveConfig(AiProviderId.OPENAI, null, null, nextModel)
                        }
                    ) {
                        Text("Switch Model")
                    }
                }
            }
        }

        // 4. Custom / Open-Source OpenAI-Compatible
        item {
            var baseUrlInput by rememberSaveable(vaultState.customBaseUrl) { mutableStateOf(vaultState.customBaseUrl) }
            var modelInput by rememberSaveable(vaultState.customModelId) { mutableStateOf(vaultState.customModelId) }
            var customKeyInput by rememberSaveable(vaultState.customApiKey) { mutableStateOf(vaultState.customApiKey) }
            var showKey by remember { mutableStateOf(false) }

            ProviderCard(
                provider = AiProviderId.CUSTOM,
                isActive = vaultState.selectedProviderId == AiProviderId.CUSTOM.id,
                isConfigured = vaultState.customBaseUrl.isNotBlank() && vaultState.customApiKey.isNotBlank(),
                statusResult = providerStatuses[AiProviderId.CUSTOM],
                isTesting = testingProvider == AiProviderId.CUSTOM,
                currentModelId = vaultState.customModelId,
                onTestConnection = { onTestConnection(AiProviderId.CUSTOM) },
                onUseProvider = { onSelectActive(AiProviderId.CUSTOM, vaultState.customModelId) }
            ) {
                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = { Text("OpenAI-Compatible Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = { Text("Model ID (e.g. meta-llama/llama-3.3-70b-instruct:free)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = customKeyInput,
                    onValueChange = { customKeyInput = it },
                    label = { Text("Provider API Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { onSaveConfig(AiProviderId.CUSTOM, customKeyInput, baseUrlInput, modelInput) },
                    modifier = Modifier.testTag("save_custom_button")
                ) {
                    Text("Save Custom Endpoint")
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: AiProviderId,
    isActive: Boolean,
    isConfigured: Boolean,
    statusResult: ProviderStatusResult?,
    isTesting: Boolean,
    currentModelId: String,
    onTestConnection: () -> Unit,
    onUseProvider: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp)
            )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = provider.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = provider.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isConfigured) StatusActiveGreen else StatusWarningAmber
                    )
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = (if (isConfigured) StatusActiveGreen else StatusWarningAmber).copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isConfigured) Icons.Outlined.CheckCircle else Icons.Outlined.Key,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (isConfigured) StatusActiveGreen else StatusWarningAmber
                        )
                        Text(
                            text = if (isConfigured) "Configured" else "Key Required",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isConfigured) StatusActiveGreen else StatusWarningAmber
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${provider.billingNote} Active model: $currentModelId",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))
            content()

            if (statusResult != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = (if (statusResult.connected) StatusActiveGreen else StatusAlertRed).copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusResult.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusResult.connected) StatusActiveGreen else StatusAlertRed,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !isTesting,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("test_provider_${provider.id}")
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test API")
                    }
                }

                Button(
                    onClick = onUseProvider,
                    enabled = isConfigured && !isActive,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isActive) "Active Engine" else "Set Active")
                }
            }
        }
    }
}
