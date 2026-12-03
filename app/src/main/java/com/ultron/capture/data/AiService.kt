package com.ultron.capture.data

import com.ultron.capture.core.ai.AiException
import com.ultron.capture.core.ai.AiProvider
import com.ultron.capture.core.ai.ChatMessage
import com.ultron.capture.core.ai.ChatRequest
import com.ultron.capture.core.ai.ProviderConfig
import com.ultron.capture.core.ai.ProviderFactory
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.data.db.AiUsageEntity
import com.ultron.capture.data.db.UsageDao
import okhttp3.OkHttpClient

/** Creates providers from settings and records every AI call (success or failure) for transparency. */
class AiService(
    private val settings: SettingsStore,
    private val usage: UsageDao,
    private val client: OkHttpClient = ProviderFactory.defaultClient(),
    /** Test hook: replaces provider construction. */
    private val providerOverride: ((ProviderConfig) -> AiProvider)? = null,
) {
    val isConfigured: Boolean
        get() = settings.state.value.providerType != ProviderType.NONE &&
            (!settings.state.value.providerType.needsApiKey || settings.state.value.hasApiKey)

    /** Returns null when no provider is configured; throws [AiException] for invalid configuration. */
    fun provider(): AiProvider? {
        if (!isConfigured) return null
        val cfg = settings.providerConfig() ?: return null
        return providerOverride?.invoke(cfg) ?: ProviderFactory.create(cfg, client)
    }

    suspend fun <T> tracked(op: String, entryId: Long? = null, provider: AiProvider, block: suspend () -> Pair<T, Pair<Int, Int>>): T {
        val start = System.currentTimeMillis()
        try {
            val (result, tokens) = block()
            usage.insert(AiUsageEntity(provider = provider.config.type.name, model = provider.config.chatModel, operation = op,
                inputTokens = tokens.first, outputTokens = tokens.second, success = true, durationMs = System.currentTimeMillis() - start, entryId = entryId))
            return result
        } catch (e: AiException) {
            usage.insert(AiUsageEntity(provider = provider.config.type.name, model = provider.config.chatModel, operation = op,
                success = false, error = e.userMessage(), durationMs = System.currentTimeMillis() - start, entryId = entryId))
            throw e
        }
    }

    /** Verifies a configuration before it is saved: lists models, then sends a tiny prompt. */
    suspend fun test(config: ProviderConfig): Result<String> = runCatching {
        val p = providerOverride?.invoke(config) ?: ProviderFactory.create(config, client)
        val models = runCatching { p.listModels() }.getOrDefault(emptyList())
        val reply = tracked("TEST", null, p) {
            val r = p.chat(ChatRequest("Reply with the single word: online", listOf(ChatMessage(ChatMessage.Role.USER, "Status check")), maxTokens = 20, temperature = 0.0))
            r to (r.inputTokens to r.outputTokens)
        }
        buildString {
            append("Connected to ${config.type.displayName} (${reply.text.take(40).trim()})")
            if (models.isNotEmpty()) append(" · ${models.size} models available")
        }
    }.recoverCatching { e -> throw if (e is AiException) Exception(e.userMessage()) else e }

    suspend fun listModels(config: ProviderConfig): List<String> =
        (providerOverride?.invoke(config) ?: ProviderFactory.create(config, client)).listModels()
}
