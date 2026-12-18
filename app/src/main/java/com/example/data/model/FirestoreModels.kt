package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

const val TARGET_TEN_BILLION_TOKENS: Long = 10_000_000_000L
const val DEFAULT_DAILY_TOKEN_LIMIT: Long = 250_000L
const val DEFAULT_GLOBAL_DAILY_LIMIT: Long = 5_000_000L
const val BOOTSTRAP_ADMIN_EMAIL: String = "chandansharma116672@gmail.com"

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val preferredTheme: String = "DARK",
    val monthlyTargetTokens: Long = TARGET_TEN_BILLION_TOKENS,
    val dailyTokenLimit: Long = DEFAULT_DAILY_TOKEN_LIMIT,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Conversation",
    val moduleId: String = "chat",
    val providerId: String = "gemini",
    val modelId: String = "gemini-4-hydrogen",
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    val totalTokens: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = "USER",
    val content: String = "",
    val providerId: String = "gemini",
    val modelId: String = "gemini-4-hydrogen",
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
    val errorFlag: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TokenLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val providerId: String = "gemini",
    val modelId: String = "gemini-4-hydrogen",
    val moduleId: String = "chat",
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val estimatedCostUsd: Double = 0.0,
    val dayKey: String = "",
    val monthKey: String = "",
    val status: String = "SUCCESS",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ErrorLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val providerId: String = "",
    val modelId: String = "",
    val errorCode: String = "",
    val message: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AdminConfig(
    @DocumentId val id: String = "",
    val monthlyCapacityTarget: Long = TARGET_TEN_BILLION_TOKENS,
    val globalDailyLimit: Long = DEFAULT_GLOBAL_DAILY_LIMIT,
    val autoFallbackEnabled: Boolean = true,
    val geminiEnabled: Boolean = true,
    val claudeEnabled: Boolean = true,
    val openaiEnabled: Boolean = true,
    val customProviderEnabled: Boolean = true,
    val maintenanceMode: Boolean = false,
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)
