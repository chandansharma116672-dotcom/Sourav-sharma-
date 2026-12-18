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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.AdminConfig
import com.example.data.model.DEFAULT_GLOBAL_DAILY_LIMIT
import com.example.data.model.ErrorLog
import com.example.data.model.TARGET_TEN_BILLION_TOKENS
import com.example.data.model.UserProfile
import com.example.ui.TokenAnalyticsSummary
import com.example.ui.theme.StatusActiveGreen
import com.example.ui.theme.StatusAlertRed
import com.example.ui.theme.StatusWarningAmber
import java.text.NumberFormat
import java.util.Locale

@Composable
fun AdminDashboardScreen(
    adminEmail: String,
    adminConfig: AdminConfig?,
    users: List<UserProfile>,
    errorLogs: List<ErrorLog>,
    tokenSummary: TokenAnalyticsSummary,
    onSaveConfig: (AdminConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val numFmt = NumberFormat.getIntegerInstance(Locale.US)
    val effective = adminConfig ?: AdminConfig()

    var geminiEnabled by remember(effective) { mutableStateOf(effective.geminiEnabled) }
    var claudeEnabled by remember(effective) { mutableStateOf(effective.claudeEnabled) }
    var openaiEnabled by remember(effective) { mutableStateOf(effective.openaiEnabled) }
    var customEnabled by remember(effective) { mutableStateOf(effective.customProviderEnabled) }
    var autoFallback by remember(effective) { mutableStateOf(effective.autoFallbackEnabled) }
    var maintenanceMode by remember(effective) { mutableStateOf(effective.maintenanceMode) }
    var monthlyTargetStr by remember(effective) { mutableStateOf(effective.monthlyCapacityTarget.toString()) }
    var dailyLimitStr by remember(effective) { mutableStateOf(effective.globalDailyLimit.toString()) }
    var reportCopied by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Column {
                    Text(
                        text = "Authorized Admin Dashboard",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "Signed in as verified admin: $adminEmail",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusActiveGreen
                    )
                }
            }
        }

        // System & Database Health
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Infrastructure & Database Status",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    StatusLine("AI Logic + App Check", "Operational (Free Tier)", true)
                    StatusLine("Cloud Firestore Enterprise", "Connected & Rule-Protected", true)
                    StatusLine("Registered Users", "${users.size} synced profile(s)", true)
                    StatusLine("Monthly Capacity Target", "${numFmt.format(effective.monthlyCapacityTarget)} tokens", true)
                }
            }
        }

        // Provider & System Governance
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Provider & System Governance",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )

                    AdminToggleRow("Google Gemini (Firebase AI Logic)", geminiEnabled) { geminiEnabled = it }
                    AdminToggleRow("Anthropic Claude Adapter", claudeEnabled) { claudeEnabled = it }
                    AdminToggleRow("OpenAI Adapter", openaiEnabled) { openaiEnabled = it }
                    AdminToggleRow("Custom / Open-Source Adapter", customEnabled) { customEnabled = it }
                    AdminToggleRow("Automatic Failover Routing", autoFallback) { autoFallback = it }
                    AdminToggleRow("Maintenance Mode", maintenanceMode) { maintenanceMode = it }

                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = monthlyTargetStr,
                        onValueChange = { monthlyTargetStr = it.filter(Char::isDigit) },
                        label = { Text("Monthly Capacity Target (Tokens)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = dailyLimitStr,
                        onValueChange = { dailyLimitStr = it.filter(Char::isDigit) },
                        label = { Text("Global Daily Safety Limit (Tokens)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val monthly = monthlyTargetStr.toLongOrNull() ?: TARGET_TEN_BILLION_TOKENS
                                val daily = dailyLimitStr.toLongOrNull() ?: DEFAULT_GLOBAL_DAILY_LIMIT
                                onSaveConfig(
                                    effective.copy(
                                        monthlyCapacityTarget = monthly,
                                        globalDailyLimit = daily,
                                        geminiEnabled = geminiEnabled,
                                        claudeEnabled = claudeEnabled,
                                        openaiEnabled = openaiEnabled,
                                        customProviderEnabled = customEnabled,
                                        autoFallbackEnabled = autoFallback,
                                        maintenanceMode = maintenanceMode
                                    )
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_admin_config_button")
                        ) {
                            Text("Deploy Settings")
                        }
                        OutlinedButton(
                            onClick = {
                                val report = buildString {
                                    appendLine("SVD AI SUPER APP - MONTHLY REPORT")
                                    appendLine("Registered Users: ${users.size}")
                                    appendLine("Admin Requests Logged: ${tokenSummary.requestCount}")
                                    appendLine("Total Input Tokens: ${tokenSummary.totalInputTokens}")
                                    appendLine("Total Output Tokens: ${tokenSummary.totalOutputTokens}")
                                    appendLine("Monthly Target: ${effective.monthlyCapacityTarget}")
                                    appendLine("Recent Errors: ${errorLogs.size}")
                                }
                                clipboard.setText(AnnotatedString(report))
                                reportCopied = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (reportCopied) "Copied!" else "Monthly Report")
                        }
                    }
                }
            }
        }

        // User Management Directory
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.PeopleOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "User Accounts (${users.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        items(users, key = { it.userId.ifBlank { it.id } }) { profile ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(profile.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        text = "Limit: ${numFmt.format(profile.dailyTokenLimit)}/d",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Error Logs
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = StatusWarningAmber
                )
                Text(
                    text = "Error Logs (${errorLogs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (errorLogs.isEmpty()) {
            item {
                Text(
                    text = "No error logs recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(errorLogs.take(20), key = { it.id.ifBlank { "${it.errorCode}_${it.hashCode()}" } }) { err ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "${err.providerId} • ${err.modelId} • ${err.errorCode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusAlertRed
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = err.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, healthy: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = if (healthy) StatusActiveGreen else StatusAlertRed
        )
    }
}

@Composable
private fun AdminToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
