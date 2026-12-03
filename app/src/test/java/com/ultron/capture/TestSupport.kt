package com.ultron.capture

import android.content.Context
import com.ultron.capture.core.ai.AiException
import com.ultron.capture.core.ai.AiProvider
import com.ultron.capture.core.ai.ChatRequest
import com.ultron.capture.core.ai.ChatResult
import com.ultron.capture.core.ai.ProviderConfig
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.data.AiService
import com.ultron.capture.data.InMemorySecretStore
import com.ultron.capture.data.VaultSnapshot
import com.ultron.capture.data.WorkScheduler
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RecordingScheduler : WorkScheduler {
    val enqueued = mutableListOf<Long>()
    var digest: Boolean? = null
    override fun enqueueProcessing(entryId: Long) { synchronized(enqueued) { enqueued += entryId } }
    override fun scheduleDigest(enabled: Boolean) { digest = enabled }
}

/** Scriptable provider: returns [replies] in order (repeating the last), or throws [error]. */
class ScriptedProvider(var replies: List<String> = emptyList(), var error: AiException? = null) : AiProvider {
    val requests = mutableListOf<ChatRequest>()
    override val config = ProviderConfig(ProviderType.OPENAI, apiKey = "test-key", chatModel = "scripted-model", embeddingModel = null)
    override val supportsEmbeddings = false
    override suspend fun chat(request: ChatRequest): ChatResult {
        requests += request
        error?.let { throw it }
        val text = replies.getOrElse(requests.size - 1) { replies.last() }
        return ChatResult(text, "scripted-model", 100, 20)
    }
    override suspend fun embed(texts: List<String>): List<FloatArray> = throw AiException(AiException.Kind.REQUEST, "embeddings unsupported")
    override suspend fun listModels() = listOf("scripted-model")
}

class TestEnv(context: Context, val provider: ScriptedProvider = ScriptedProvider()) {
    val scheduler = RecordingScheduler()
    val container = AppContainer(
        context,
        database = UltronDatabase.build(context, inMemory = true),
        secretStore = lazy { InMemorySecretStore() },
        scheduler = scheduler,
        aiServiceFactory = { settings, db -> AiService(settings, db.usage(), providerOverride = { provider }) },
    )
    val repo get() = container.repository

    init { runBlocking { repo.ensureSeeded() } }

    fun enableAi() = container.settings.saveProvider(ProviderType.OPENAI, "https://api.openai.com/v1", "scripted-model", "", "test-key")

    fun awaitSnapshot(timeoutMs: Long = 10_000, predicate: (VaultSnapshot) -> Boolean): VaultSnapshot =
        runBlocking { withTimeout(timeoutMs) { repo.snapshot.first { it.loaded && predicate(it) } } }

    fun close() = container.database.close()
}
