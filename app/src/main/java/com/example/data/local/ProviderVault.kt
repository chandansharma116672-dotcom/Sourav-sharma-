package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.providerVaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "svd_provider_vault"
)

data class ProviderVaultState(
    val claudeApiKey: String = "",
    val openaiApiKey: String = "",
    val customApiKey: String = "",
    val customBaseUrl: String = "https://openrouter.ai/api/v1",
    val customModelId: String = "meta-llama/llama-3.3-70b-instruct:free",
    val claudeModelId: String = "claude-sonnet-4-20250514",
    val openaiModelId: String = "gpt-4o-mini",
    val geminiModelId: String = "gemini-4-hydrogen",
    val autoFallbackEnabled: Boolean = true,
    val selectedProviderId: String = "gemini"
)

class ProviderVault(private val context: Context) {

    private object Keys {
        val CLAUDE_KEY_ENC = stringPreferencesKey("claude_key_enc")
        val OPENAI_KEY_ENC = stringPreferencesKey("openai_key_enc")
        val CUSTOM_KEY_ENC = stringPreferencesKey("custom_key_enc")
        val CUSTOM_BASE_URL = stringPreferencesKey("custom_base_url")
        val CUSTOM_MODEL_ID = stringPreferencesKey("custom_model_id")
        val CLAUDE_MODEL_ID = stringPreferencesKey("claude_model_id")
        val OPENAI_MODEL_ID = stringPreferencesKey("openai_model_id")
        val GEMINI_MODEL_ID = stringPreferencesKey("gemini_model_id")
        val AUTO_FALLBACK = booleanPreferencesKey("auto_fallback")
        val SELECTED_PROVIDER = stringPreferencesKey("selected_provider")
    }

    val stateFlow: Flow<ProviderVaultState> = context.providerVaultDataStore.data.map { prefs ->
        ProviderVaultState(
            claudeApiKey = decrypt(prefs[Keys.CLAUDE_KEY_ENC]),
            openaiApiKey = decrypt(prefs[Keys.OPENAI_KEY_ENC]),
            customApiKey = decrypt(prefs[Keys.CUSTOM_KEY_ENC]),
            customBaseUrl = prefs[Keys.CUSTOM_BASE_URL] ?: "https://openrouter.ai/api/v1",
            customModelId = prefs[Keys.CUSTOM_MODEL_ID] ?: "meta-llama/llama-3.3-70b-instruct:free",
            claudeModelId = prefs[Keys.CLAUDE_MODEL_ID] ?: "claude-sonnet-4-20250514",
            openaiModelId = prefs[Keys.OPENAI_MODEL_ID] ?: "gpt-4o-mini",
            geminiModelId = prefs[Keys.GEMINI_MODEL_ID] ?: "gemini-4-hydrogen",
            autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK] ?: true,
            selectedProviderId = prefs[Keys.SELECTED_PROVIDER] ?: "gemini"
        )
    }

    suspend fun getSnapshot(): ProviderVaultState = stateFlow.first()

    suspend fun saveProviderConfig(
        providerId: String,
        apiKey: String? = null,
        baseUrl: String? = null,
        modelId: String? = null
    ) {
        context.providerVaultDataStore.edit { prefs ->
            when (providerId) {
                "gemini" -> {
                    if (!modelId.isNullOrBlank()) prefs[Keys.GEMINI_MODEL_ID] = modelId.trim()
                }
                "claude" -> {
                    if (apiKey != null) {
                        if (apiKey.isBlank()) prefs.remove(Keys.CLAUDE_KEY_ENC)
                        else prefs[Keys.CLAUDE_KEY_ENC] = encrypt(apiKey.trim())
                    }
                    if (!modelId.isNullOrBlank()) prefs[Keys.CLAUDE_MODEL_ID] = modelId.trim()
                }
                "openai" -> {
                    if (apiKey != null) {
                        if (apiKey.isBlank()) prefs.remove(Keys.OPENAI_KEY_ENC)
                        else prefs[Keys.OPENAI_KEY_ENC] = encrypt(apiKey.trim())
                    }
                    if (!modelId.isNullOrBlank()) prefs[Keys.OPENAI_MODEL_ID] = modelId.trim()
                }
                "custom" -> {
                    if (apiKey != null) {
                        if (apiKey.isBlank()) prefs.remove(Keys.CUSTOM_KEY_ENC)
                        else prefs[Keys.CUSTOM_KEY_ENC] = encrypt(apiKey.trim())
                    }
                    if (!baseUrl.isNullOrBlank()) prefs[Keys.CUSTOM_BASE_URL] = baseUrl.trim().trimEnd('/')
                    if (!modelId.isNullOrBlank()) prefs[Keys.CUSTOM_MODEL_ID] = modelId.trim()
                }
            }
        }
    }

    suspend fun setSelectedProviderAndModel(providerId: String, modelId: String) {
        context.providerVaultDataStore.edit { prefs ->
            prefs[Keys.SELECTED_PROVIDER] = providerId
            when (providerId) {
                "gemini" -> prefs[Keys.GEMINI_MODEL_ID] = modelId
                "claude" -> prefs[Keys.CLAUDE_MODEL_ID] = modelId
                "openai" -> prefs[Keys.OPENAI_MODEL_ID] = modelId
                "custom" -> prefs[Keys.CUSTOM_MODEL_ID] = modelId
            }
        }
    }

    suspend fun setAutoFallback(enabled: Boolean) {
        context.providerVaultDataStore.edit { prefs ->
            prefs[Keys.AUTO_FALLBACK] = enabled
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "svd_provider_vault_aes_key"
        val existing = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherText.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherText, 0, combined, 1 + iv.size, cipherText.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String?): String {
        if (encoded.isNullOrBlank()) return ""
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLength)
            val cipherText = combined.copyOfRange(1 + ivLength, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }
}
