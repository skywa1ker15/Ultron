package com.ultron.capture.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object ProviderFactory {
    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun create(config: ProviderConfig, client: OkHttpClient = defaultClient()): AiProvider {
        if (config.type == ProviderType.NONE) throw AiException(AiException.Kind.NOT_CONFIGURED, "No provider selected")
        EndpointPolicy.validate(config.baseUrl)?.let { throw AiException(AiException.Kind.INVALID_ENDPOINT, it) }
        if (config.type.needsApiKey && config.apiKey.isBlank()) throw AiException(AiException.Kind.NOT_CONFIGURED, "API key missing for ${config.type.displayName}")
        if (config.chatModel.isBlank()) throw AiException(AiException.Kind.NOT_CONFIGURED, "No model selected")
        return when (config.type) {
            ProviderType.GEMINI -> GeminiProvider(config, client)
            ProviderType.ANTHROPIC -> AnthropicProvider(config, client)
            ProviderType.OPENAI, ProviderType.LOCAL, ProviderType.RELAY -> OpenAiCompatibleProvider(config, client)
            ProviderType.NONE -> error("unreachable")
        }
    }
}

/** Shared HTTP plumbing with consistent, key-free error reporting. */
abstract class HttpProvider(final override val config: ProviderConfig, private val client: OkHttpClient) : AiProvider {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    protected val base: String = config.baseUrl.trim().trimEnd('/')

    protected abstract fun authHeaders(): Map<String, String>

    protected suspend fun post(path: String, body: JsonObject): JsonObject = execute(
        Request.Builder().url(url(path)).post(body.toString().toRequestBody(jsonType)),
    )

    protected suspend fun get(path: String): JsonObject = execute(Request.Builder().url(url(path)).get())

    private fun url(path: String) = ("$base/${path.trimStart('/')}").toHttpUrlOrNull()
        ?: throw AiException(AiException.Kind.INVALID_ENDPOINT, "Invalid endpoint URL")

    private suspend fun execute(builder: Request.Builder): JsonObject = withContext(Dispatchers.IO) {
        authHeaders().forEach { (k, v) -> builder.header(k, v) }
        builder.header("Accept", "application/json")
        val call = client.newCall(builder.build())
        val response = try { call.await() } catch (e: IOException) {
            throw AiException(AiException.Kind.NETWORK, e.message?.take(160) ?: e.javaClass.simpleName, cause = null)
        }
        response.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val detail = errorDetail(text)
                val kind = when (r.code) {
                    401, 403 -> AiException.Kind.AUTH
                    408, 429 -> AiException.Kind.RATE_LIMIT
                    in 500..599 -> AiException.Kind.SERVER
                    else -> AiException.Kind.REQUEST
                }
                throw AiException(kind, "HTTP ${r.code}: $detail", r.code)
            }
            runCatching { AiJson.json.parseToJsonElement(text).jsonObject }.getOrElse {
                throw AiException(AiException.Kind.BAD_RESPONSE, "Response was not JSON")
            }
        }
    }

    private fun errorDetail(body: String): String {
        val obj = runCatching { AiJson.json.parseToJsonElement(body).jsonObject }.getOrNull()
        val msg = obj?.get("error")?.let { e ->
            if (e is JsonObject) e["message"]?.jsonPrimitive?.contentOrNull else (e as? JsonPrimitive)?.contentOrNull
        } ?: obj?.get("message")?.jsonPrimitive?.contentOrNull ?: body
        return redact(msg.replace(Regex("\\s+"), " ").take(300))
    }

    /** Defensive: never echo anything that looks like the configured key. */
    protected fun redact(s: String): String =
        if (config.apiKey.length >= 8) s.replace(config.apiKey, "<redacted>") else s

    override suspend fun listModels(): List<String> = emptyList()
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

/** OpenAI API, and any OpenAI-compatible server (Ollama, LM Studio, vLLM, the Ultron relay). */
class OpenAiCompatibleProvider(config: ProviderConfig, client: OkHttpClient) : HttpProvider(config, client) {
    override val supportsEmbeddings get() = config.useEmbeddings && !config.embeddingModel.isNullOrBlank()

    override fun authHeaders() = if (config.apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${config.apiKey}")

    override suspend fun chat(request: ChatRequest): ChatResult {
        val body = buildJsonObject {
            put("model", config.chatModel)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", request.system) }
                request.messages.forEach { m ->
                    addJsonObject { put("role", if (m.role == ChatMessage.Role.USER) "user" else "assistant"); put("content", m.content) }
                }
            }
            put("temperature", request.temperature)
            put("max_tokens", request.maxTokens)
            if (request.jsonMode && config.type == ProviderType.OPENAI) putJsonObject("response_format") { put("type", "json_object") }
            put("stream", false)
        }
        val res = post("chat/completions", body)
        val choice = res["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw AiException(AiException.Kind.BAD_RESPONSE, "No choices in response")
        val text = choice["message"]?.jsonObject?.get("content").str()
            ?: throw AiException(AiException.Kind.BAD_RESPONSE, "Empty message")
        val usage = res["usage"] as? JsonObject
        return ChatResult(
            text, res["model"].str() ?: config.chatModel,
            usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0,
            usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        val model = config.embeddingModel ?: throw AiException(AiException.Kind.NOT_CONFIGURED, "No embedding model")
        val res = post("embeddings", buildJsonObject {
            put("model", model)
            putJsonArray("input") { texts.forEach { add(it) } }
        })
        val data = res["data"]?.jsonArray ?: throw AiException(AiException.Kind.BAD_RESPONSE, "No embedding data")
        val sorted = data.map { it.jsonObject }.sortedBy { it["index"]?.jsonPrimitive?.intOrNull ?: 0 }
        if (sorted.size != texts.size) throw AiException(AiException.Kind.BAD_RESPONSE, "Embedding count mismatch")
        return sorted.map { o -> o["embedding"]!!.jsonArray.map { it.jsonPrimitive.floatOrNull ?: 0f }.toFloatArray() }
    }

    override suspend fun listModels(): List<String> =
        get("models")["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"].str() }?.sorted().orEmpty()
}

class AnthropicProvider(config: ProviderConfig, client: OkHttpClient) : HttpProvider(config, client) {
    override val supportsEmbeddings = false

    override fun authHeaders() = mapOf("x-api-key" to config.apiKey, "anthropic-version" to "2023-06-01")

    override suspend fun chat(request: ChatRequest): ChatResult {
        val body = buildJsonObject {
            put("model", config.chatModel)
            put("max_tokens", request.maxTokens)
            put("system", request.system)
            put("temperature", request.temperature)
            putJsonArray("messages") {
                request.messages.forEach { m ->
                    addJsonObject { put("role", if (m.role == ChatMessage.Role.USER) "user" else "assistant"); put("content", m.content) }
                }
            }
        }
        val res = post("messages", body)
        val text = res["content"]?.jsonArray
            ?.mapNotNull { it.jsonObject.takeIf { o -> o["type"].str() == "text" }?.get("text").str() }
            ?.joinToString("")
        if (text.isNullOrBlank()) {
            val stop = res["stop_reason"].str()
            throw AiException(if (stop == "refusal") AiException.Kind.BLOCKED else AiException.Kind.BAD_RESPONSE, "No text content (stop_reason=$stop)")
        }
        val usage = res["usage"] as? JsonObject
        return ChatResult(
            text, res["model"].str() ?: config.chatModel,
            usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: 0,
            usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> =
        throw AiException(AiException.Kind.NOT_CONFIGURED, "Anthropic does not provide an embeddings API; offline semantic search is used")

    override suspend fun listModels(): List<String> =
        get("models")["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"].str() }.orEmpty()
}

class GeminiProvider(config: ProviderConfig, client: OkHttpClient) : HttpProvider(config, client) {
    override val supportsEmbeddings get() = config.useEmbeddings && !config.embeddingModel.isNullOrBlank()

    override fun authHeaders() = mapOf("x-goog-api-key" to config.apiKey)

    private fun modelPath(m: String) = if (m.startsWith("models/")) m else "models/$m"

    override suspend fun chat(request: ChatRequest): ChatResult {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", request.system) } } }
            putJsonArray("contents") {
                request.messages.forEach { m ->
                    addJsonObject {
                        put("role", if (m.role == ChatMessage.Role.USER) "user" else "model")
                        putJsonArray("parts") { addJsonObject { put("text", m.content) } }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", request.temperature)
                put("maxOutputTokens", request.maxTokens.coerceAtLeast(4096))
                if (request.jsonMode) put("responseMimeType", "application/json")
            }
        }
        val res = post("${modelPath(config.chatModel)}:generateContent", body)
        (res["promptFeedback"] as? JsonObject)?.get("blockReason").str()?.let {
            throw AiException(AiException.Kind.BLOCKED, "Prompt blocked: $it")
        }
        val candidate = res["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw AiException(AiException.Kind.BAD_RESPONSE, "No candidates")
        val text = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
            ?.filter { (it.jsonObject["thought"] as? JsonPrimitive)?.contentOrNull != "true" }
            ?.mapNotNull { it.jsonObject["text"].str() }?.joinToString("")
        if (text.isNullOrBlank()) throw AiException(AiException.Kind.BAD_RESPONSE, "Empty candidate (finishReason=${candidate["finishReason"].str()})")
        val usage = res["usageMetadata"] as? JsonObject
        return ChatResult(
            text, res["modelVersion"].str() ?: config.chatModel,
            usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull ?: 0,
            usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        val model = modelPath(config.embeddingModel ?: throw AiException(AiException.Kind.NOT_CONFIGURED, "No embedding model"))
        val res = post("$model:batchEmbedContents", buildJsonObject {
            putJsonArray("requests") {
                texts.forEach { t ->
                    addJsonObject {
                        put("model", model)
                        putJsonObject("content") { putJsonArray("parts") { addJsonObject { put("text", t) } } }
                    }
                }
            }
        })
        val list = res["embeddings"]?.jsonArray ?: throw AiException(AiException.Kind.BAD_RESPONSE, "No embeddings")
        if (list.size != texts.size) throw AiException(AiException.Kind.BAD_RESPONSE, "Embedding count mismatch")
        return list.map { e -> (e.jsonObject["values"] as JsonArray).map { it.jsonPrimitive.floatOrNull ?: 0f }.toFloatArray() }
    }

    override suspend fun listModels(): List<String> =
        get("models?pageSize=200")["models"]?.jsonArray?.mapNotNull { m ->
            val o = m.jsonObject
            val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty()
            o["name"].str()?.removePrefix("models/")?.takeIf { "generateContent" in methods || "embedContent" in methods }
        }.orEmpty()
}
