package com.ultron.capture.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ultron.capture.core.ai.ProviderConfig
import com.ultron.capture.core.ai.ProviderType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores secrets (API keys, relay tokens) encrypted with a non-exportable Android Keystore key. */
interface SecretStore {
    fun get(name: String): String?
    fun put(name: String, value: String?)
}

class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.getSharedPreferences("ultron_secrets", Context.MODE_PRIVATE)
    private val alias = "ultron_capture_secrets_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun get(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }.getOrNull() // e.g. restored to another device: key is unrecoverable by design
    }

    override fun put(name: String, value: String?) {
        if (value.isNullOrEmpty()) { prefs.edit().remove(name).apply(); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }
}

class InMemorySecretStore : SecretStore {
    private val map = mutableMapOf<String, String>()
    override fun get(name: String) = map[name]
    override fun put(name: String, value: String?) { if (value.isNullOrEmpty()) map.remove(name) else map[name] = value }
}

data class AppSettings(
    val providerType: ProviderType = ProviderType.NONE,
    val baseUrl: String = "",
    val chatModel: String = "",
    val embeddingModel: String = "",
    val useEmbeddings: Boolean = true,
    val autoOrganize: Boolean = true,
    val dailyDigest: Boolean = false,
    val aiSemanticSearch: Boolean = true,
    val hasApiKey: Boolean = false,
    /** SYSTEM, DARK or LIGHT */
    val theme: String = "SYSTEM",
    /** SYSTEM (follow the OS), FULL or REDUCED */
    val motion: String = "SYSTEM",
    /** RED, SILVER or BLUE */
    val accent: String = "RED",
)

class SettingsStore(context: Context, private val secrets: Lazy<SecretStore>) {
    private val prefs: SharedPreferences = context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    private fun keyName(type: ProviderType) = "api_key_${type.name}"

    private fun read(): AppSettings {
        val type = runCatching { ProviderType.valueOf(prefs.getString("provider", "NONE")!!) }.getOrDefault(ProviderType.NONE)
        return AppSettings(
            providerType = type,
            baseUrl = prefs.getString("base_url_${type.name}", null) ?: type.defaultBaseUrl,
            chatModel = prefs.getString("chat_model_${type.name}", null) ?: type.defaultChatModel,
            embeddingModel = prefs.getString("embed_model_${type.name}", null) ?: (type.defaultEmbeddingModel ?: ""),
            useEmbeddings = prefs.getBoolean("use_embeddings", true),
            autoOrganize = prefs.getBoolean("auto_organize", true),
            dailyDigest = prefs.getBoolean("daily_digest", false),
            aiSemanticSearch = prefs.getBoolean("ai_semantic_search", true),
            hasApiKey = prefs.getBoolean("has_key_${type.name}", false),
            theme = prefs.getString("theme", "SYSTEM") ?: "SYSTEM",
            motion = prefs.getString("motion", "SYSTEM") ?: "SYSTEM",
            accent = prefs.getString("accent", "RED") ?: "RED",
        )
    }

    /** Values stored for a provider without switching to it (used by the settings form). */
    fun storedFor(type: ProviderType): AppSettings = read().copy(
        providerType = type,
        baseUrl = prefs.getString("base_url_${type.name}", null) ?: type.defaultBaseUrl,
        chatModel = prefs.getString("chat_model_${type.name}", null) ?: type.defaultChatModel,
        embeddingModel = prefs.getString("embed_model_${type.name}", null) ?: (type.defaultEmbeddingModel ?: ""),
        hasApiKey = prefs.getBoolean("has_key_${type.name}", false),
    )

    fun saveProvider(type: ProviderType, baseUrl: String, chatModel: String, embeddingModel: String, apiKey: String?) {
        prefs.edit()
            .putString("provider", type.name)
            .putString("base_url_${type.name}", baseUrl.trim())
            .putString("chat_model_${type.name}", chatModel.trim())
            .putString("embed_model_${type.name}", embeddingModel.trim())
            .apply()
        if (apiKey != null) {
            secrets.value.put(keyName(type), apiKey.trim())
            prefs.edit().putBoolean("has_key_${type.name}", apiKey.isNotBlank()).apply()
        }
        _state.value = read()
    }

    fun clearApiKey(type: ProviderType) {
        secrets.value.put(keyName(type), null)
        prefs.edit().putBoolean("has_key_${type.name}", false).apply()
        _state.value = read()
    }

    fun setFlag(name: String, value: Boolean) {
        prefs.edit().putBoolean(name, value).apply()
        _state.value = read()
    }

    fun setString(name: String, value: String) { prefs.edit().putString(name, value).apply(); _state.value = read() }
    fun setTheme(v: String) = setString("theme", v)
    fun setMotion(v: String) = setString("motion", v)
    fun setAccent(v: String) = setString("accent", v)
    fun setAutoOrganize(v: Boolean) = setFlag("auto_organize", v)
    fun setDailyDigest(v: Boolean) = setFlag("daily_digest", v)
    fun setUseEmbeddings(v: Boolean) = setFlag("use_embeddings", v)
    fun setAiSemanticSearch(v: Boolean) = setFlag("ai_semantic_search", v)

    var seeded: Boolean
        get() = prefs.getBoolean("seeded", false)
        set(v) { prefs.edit().putBoolean("seeded", v).apply() }

    /** Builds the provider configuration, reading the decrypted key only when actually needed. */
    fun providerConfig(override: AppSettings? = null, apiKeyOverride: String? = null): ProviderConfig? {
        val s = override ?: state.value
        if (s.providerType == ProviderType.NONE) return null
        val key = apiKeyOverride ?: secrets.value.get(keyName(s.providerType)).orEmpty()
        return ProviderConfig(
            type = s.providerType,
            baseUrl = s.baseUrl,
            apiKey = key,
            chatModel = s.chatModel,
            embeddingModel = s.embeddingModel.ifBlank { null },
            useEmbeddings = s.useEmbeddings,
        )
    }
}
