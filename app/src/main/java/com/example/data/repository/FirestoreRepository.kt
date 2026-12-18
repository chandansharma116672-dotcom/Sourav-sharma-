package com.example.data.repository

import com.example.data.model.AdminConfig
import com.example.data.model.BOOTSTRAP_ADMIN_EMAIL
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.DEFAULT_DAILY_TOKEN_LIMIT
import com.example.data.model.ErrorLog
import com.example.data.model.TARGET_TEN_BILLION_TOKENS
import com.example.data.model.TokenLog
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun <T> unwrapFirestoreErrors(
        flow: Flow<T>,
        operationType: OperationType,
        path: String,
        expectedUid: String?
    ): Flow<T> = flow.catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && (expectedUid == null || auth.currentUser?.uid == expectedUid)) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw (firestoreError ?: error)
    }

    // --- User Profile ---

    fun observeUserProfile(userId: String): Flow<UserProfile?> {
        val path = "users/$userId"
        val stream = db.collection("users").document(userId)
            .snapshots()
            .map { snapshot ->
                snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.GET, path, userId)
    }

    suspend fun ensureUserProfile(
        displayName: String,
        email: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            val safeName = displayName.trim().ifBlank { "SVD User" }.take(80)
            val safeEmail = email.trim().take(120)
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "preferredTheme" to "DARK",
                    "monthlyTargetTokens" to TARGET_TEN_BILLION_TOKENS,
                    "dailyTokenLimit" to DEFAULT_DAILY_TOKEN_LIMIT,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                docRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "email" to safeEmail,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateThemePreference(theme: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        val validTheme = if (theme in listOf("DARK", "LIGHT", "SYSTEM")) theme else "DARK"
        return try {
            db.collection("users").document(uid)
                .update(
                    mapOf(
                        "preferredTheme" to validTheme,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Admin Verification ---

    suspend fun checkIsAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        if (user.isEmailVerified && user.email?.equals(BOOTSTRAP_ADMIN_EMAIL, ignoreCase = true) == true) {
            return true
        }
        return try {
            val snap = db.collection("admins").document(user.uid).get().await()
            snap.exists()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "admins/${user.uid}")
            false
        }
    }

    // --- Conversations ---

    fun observeConversations(userId: String): Flow<List<Conversation>> {
        val path = "users/$userId/conversations"
        val stream = db.collection("users").document(userId)
            .collection("conversations")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(Conversation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.LIST, path, userId)
    }

    suspend fun createConversation(
        title: String,
        moduleId: String,
        providerId: String,
        modelId: String
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("conversations").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to title.trim().ifBlank { "New Conversation" }.take(120),
                "moduleId" to moduleId.take(40).ifBlank { "chat" },
                "providerId" to providerId.take(40).ifBlank { "gemini" },
                "modelId" to modelId.take(80).ifBlank { "gemini-4-hydrogen" },
                "lastMessagePreview" to "",
                "messageCount" to 0L,
                "totalTokens" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun renameConversation(conversationId: String, newTitle: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val safeTitle = newTitle.trim().ifBlank { "Untitled Chat" }.take(120)
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "title" to safeTitle,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateConversationMeta(
        conversationId: String,
        preview: String,
        moduleId: String,
        providerId: String,
        modelId: String,
        addedMessages: Long,
        addedTokens: Long,
        autoTitle: String? = null
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            path = docRef.path
            val updates = mutableMapOf<String, Any>(
                "moduleId" to moduleId.take(40).ifBlank { "chat" },
                "providerId" to providerId.take(40).ifBlank { "gemini" },
                "modelId" to modelId.take(80).ifBlank { "gemini-4-hydrogen" },
                "lastMessagePreview" to preview.replace("\n", " ").trim().take(300),
                "messageCount" to FieldValue.increment(addedMessages.coerceAtLeast(0L)),
                "totalTokens" to FieldValue.increment(addedTokens.coerceAtLeast(0L)),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!autoTitle.isNullOrBlank()) {
                updates["title"] = autoTitle.trim().take(120)
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(conversationId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            path = convRef.path
            // Delete messages in batches first
            val msgs = convRef.collection("messages").get().await()
            val batch = db.batch()
            msgs.documents.forEach { batch.delete(it.reference) }
            batch.delete(convRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Messages ---

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> {
        val path = "users/$userId/conversations/$conversationId/messages"
        val stream = db.collection("users").document(userId)
            .collection("conversations").document(conversationId)
            .collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.LIST, path, userId)
    }

    suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        providerId: String,
        modelId: String,
        inputTokens: Long = 0L,
        outputTokens: Long = 0L,
        attachmentName: String? = null,
        attachmentMime: String? = null,
        errorFlag: Boolean = false
    ): Result<String> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            val safeRole = if (role in listOf("USER", "ASSISTANT", "SYSTEM")) role else "USER"
            val safeContent = content.ifBlank { "(empty)" }.take(50_000)
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .collection("messages").document()
            path = docRef.path
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "conversationId" to conversationId,
                "role" to safeRole,
                "content" to safeContent,
                "providerId" to providerId.take(40).ifBlank { "gemini" },
                "modelId" to modelId.take(80).ifBlank { "gemini-4-hydrogen" },
                "inputTokens" to inputTokens.coerceIn(0L, 10_000_000L),
                "outputTokens" to outputTokens.coerceIn(0L, 10_000_000L),
                "attachmentName" to attachmentName?.take(200)?.takeIf { it.isNotBlank() },
                "attachmentMime" to attachmentMime?.take(100)?.takeIf { it.isNotBlank() },
                "errorFlag" to errorFlag,
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMessage(conversationId: String, messageId: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .collection("messages").document(messageId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Token Usage Tracking ---

    fun observeTokenLogs(userId: String): Flow<List<TokenLog>> {
        val path = "users/$userId/token_logs"
        val stream = db.collection("users").document(userId)
            .collection("token_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(500)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(TokenLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.LIST, path, userId)
    }

    suspend fun logTokenUsage(
        providerId: String,
        modelId: String,
        moduleId: String,
        inputTokens: Long,
        outputTokens: Long,
        estimatedCostUsd: Double,
        status: String = "SUCCESS"
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/token_logs"
        return try {
            val uid = requireUserId()
            val now = Date()
            val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)
            val monthKey = SimpleDateFormat("yyyy-MM", Locale.US).format(now)
            val safeStatus = if (status in listOf("SUCCESS", "FALLBACK", "ERROR")) status else "SUCCESS"
            val docRef = db.collection("users").document(uid)
                .collection("token_logs").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "providerId" to providerId.take(40).ifBlank { "gemini" },
                "modelId" to modelId.take(80).ifBlank { "gemini-4-hydrogen" },
                "moduleId" to moduleId.take(40).ifBlank { "chat" },
                "inputTokens" to inputTokens.coerceIn(0L, 10_000_000L),
                "outputTokens" to outputTokens.coerceIn(0L, 10_000_000L),
                "estimatedCostUsd" to estimatedCostUsd.coerceAtLeast(0.0),
                "dayKey" to dayKey,
                "monthKey" to monthKey,
                "status" to safeStatus,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // --- Error Logs ---

    fun observeErrorLogs(userId: String): Flow<List<ErrorLog>> {
        val path = "users/$userId/error_logs"
        val stream = db.collection("users").document(userId)
            .collection("error_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(100)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(ErrorLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.LIST, path, userId)
    }

    suspend fun logError(
        providerId: String,
        modelId: String,
        errorCode: String,
        message: String
    ): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauth"}/error_logs"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("error_logs").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "providerId" to providerId.take(40).ifBlank { "system" },
                "modelId" to modelId.take(80).ifBlank { "unknown" },
                "errorCode" to errorCode.take(60).ifBlank { "UNKNOWN" },
                "message" to message.take(1000).ifBlank { "Unknown error" },
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // --- Admin Governance (Authorized Admin Only) ---

    fun observeAdminConfig(): Flow<AdminConfig?> {
        val path = "admin_config/platform"
        val stream = db.collection("admin_config").document("platform")
            .snapshots()
            .map { snapshot ->
                snapshot.toObject(AdminConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.GET, path, null)
    }

    fun observeAllUsersForAdmin(): Flow<List<UserProfile>> {
        val path = "users"
        val stream = db.collection("users")
            .limit(100)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        return unwrapFirestoreErrors(stream, OperationType.LIST, path, null)
    }

    suspend fun saveAdminConfig(config: AdminConfig): Result<Unit> {
        val path = "admin_config/platform"
        return try {
            val uid = requireUserId()
            val payload = mapOf(
                "monthlyCapacityTarget" to config.monthlyCapacityTarget.coerceIn(1000L, 100_000_000_000L),
                "globalDailyLimit" to config.globalDailyLimit.coerceIn(1000L, 10_000_000_000L),
                "autoFallbackEnabled" to config.autoFallbackEnabled,
                "geminiEnabled" to config.geminiEnabled,
                "claudeEnabled" to config.claudeEnabled,
                "openaiEnabled" to config.openaiEnabled,
                "customProviderEnabled" to config.customProviderEnabled,
                "maintenanceMode" to config.maintenanceMode,
                "updatedBy" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("admin_config").document("platform").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }
}
