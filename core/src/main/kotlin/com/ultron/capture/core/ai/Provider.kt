package com.ultron.capture.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.URI

enum class ProviderType(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultChatModel: String,
    val defaultEmbeddingModel: String?,
    val needsApiKey: Boolean,
) {
    NONE("Offline only (no AI)", "", "", null, false),
    GEMINI("Google Gemini API", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash", "gemini-embedding-001", true),
    ANTHROPIC("Anthropic Claude API", "https://api.anthropic.com/v1", "claude-haiku-5-5", null, true),
    OPENAI("OpenAI API", "https://api.openai.com/v1", "gpt-4.1-mini", "text-embedding-3-small", true),
    LOCAL("Local model (Ollama / LM Studio)", "http://192.168.1.10:11434/v1", "llama3.1:8b", "nomic-embed-text", false),
    RELAY("Ultron Relay (keys stay on your server)", "http://192.168.1.10:8787/v1", "default", "default", true),
}

data class ProviderConfig(
    val type: ProviderType,
    val baseUrl: String = type.defaultBaseUrl,
    /** Secret. Never logged, never exported, never included in error messages. */
    val apiKey: String = "",
    val chatModel: String = type.defaultChatModel,
    val embeddingModel: String? = type.defaultEmbeddingModel,
    val useEmbeddings: Boolean = true,
) {
    override fun toString() = "ProviderConfig(type=$type, baseUrl=$baseUrl, chatModel=$chatModel, embeddingModel=$embeddingModel, apiKey=${if (apiKey.isBlank()) "<none>" else "<redacted>"})"
}

data class ChatMessage(val role: Role, val content: String) {
    enum class Role { USER, ASSISTANT }
}

data class ChatRequest(
    val system: String,
    val messages: List<ChatMessage>,
    val jsonMode: Boolean = false,
    val maxTokens: Int = 2048,
    val temperature: Double = 0.2,
)

data class ChatResult(val text: String, val model: String, val inputTokens: Int = 0, val outputTokens: Int = 0)

class AiException(val kind: Kind, message: String, val httpCode: Int? = null, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind { NOT_CONFIGURED, INVALID_ENDPOINT, AUTH, RATE_LIMIT, NETWORK, SERVER, REQUEST, BAD_RESPONSE, BLOCKED }

    /** Whether retrying later may succeed. */
    val retryable get() = kind == Kind.RATE_LIMIT || kind == Kind.NETWORK || kind == Kind.SERVER

    fun userMessage(): String = when (kind) {
        Kind.NOT_CONFIGURED -> "No AI provider is configured. Captures are organised offline."
        Kind.INVALID_ENDPOINT -> "Endpoint rejected: $message"
        Kind.AUTH -> "The provider rejected the API key (HTTP ${httpCode ?: "?"}). Check the key and that your account has API access."
        Kind.RATE_LIMIT -> "Rate limit or quota reached. Ultron will retry later."
        Kind.NETWORK -> "Could not reach the AI provider: $message"
        Kind.SERVER -> "The AI provider had a server error (HTTP ${httpCode ?: "?"}). Ultron will retry later."
        Kind.REQUEST -> "The provider refused the request: $message"
        Kind.BAD_RESPONSE -> "The provider returned an unusable response: $message"
        Kind.BLOCKED -> "The provider blocked this content: $message"
    }
}

interface AiProvider {
    val config: ProviderConfig
    val supportsEmbeddings: Boolean
    suspend fun chat(request: ChatRequest): ChatResult
    /** Returns one vector per input text. Throws [AiException] on failure. */
    suspend fun embed(texts: List<String>): List<FloatArray>
    suspend fun listModels(): List<String>
}

/**
 * Restricts where requests may be sent. HTTPS is required for every public host;
 * plain HTTP is only allowed for loopback, private-LAN, link-local, Tailscale (CGNAT)
 * and *.local hosts, which is where local models and the relay run.
 */
object EndpointPolicy {
    fun validate(baseUrl: String): String? {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return "Not a valid URL"
        val scheme = uri.scheme?.lowercase() ?: return "URL must start with https:// or http://"
        val host = uri.host?.lowercase() ?: return "URL has no host"
        if (uri.userInfo != null) return "Credentials must not be embedded in the URL"
        return when (scheme) {
            "https" -> null
            "http" -> if (isLocalHost(host)) null else "Plain HTTP is only allowed for local/private network hosts. Use https:// for $host"
            else -> "Unsupported scheme: $scheme"
        }
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".ts.net")) return true
        val parts = h.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size == 4 && h.count { it == '.' } == 3) {
            val (a, b) = parts
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (':' in h) return runCatching { InetAddress.getByName(h).let { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress } }.getOrDefault(false) || h.startsWith("fd") || h.startsWith("fc")
        return false
    }
}

object AiJson {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; encodeDefaults = true }

    /** Finds the first JSON object in model output (handles code fences and chatter). */
    fun extractObject(text: String): JsonObject? {
        val stripped = text.trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix("```").trim()
        runCatching { return json.parseToJsonElement(stripped).jsonObject }
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0; var inString = false; var escape = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return runCatching { json.parseToJsonElement(text.substring(start, i + 1)).jsonObject }.getOrNull() }
            }
        }
        return null
    }
}
