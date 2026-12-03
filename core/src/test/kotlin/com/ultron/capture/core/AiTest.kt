package com.ultron.capture.core

import com.ultron.capture.core.ai.AiAnalyzer
import com.ultron.capture.core.ai.AiException
import com.ultron.capture.core.ai.AiJson
import com.ultron.capture.core.ai.AnalysisContext
import com.ultron.capture.core.ai.AssistantEngine
import com.ultron.capture.core.ai.ChatMessage
import com.ultron.capture.core.ai.ChatRequest
import com.ultron.capture.core.ai.ContextEntry
import com.ultron.capture.core.ai.EndpointPolicy
import com.ultron.capture.core.ai.Intent
import com.ultron.capture.core.ai.OfflineAssistant
import com.ultron.capture.core.ai.ProviderConfig
import com.ultron.capture.core.ai.ProviderFactory
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.core.ai.RelatedCandidate
import com.ultron.capture.core.ai.RetrievalPlanner
import com.ultron.capture.core.analysis.AnalysisSource
import com.ultron.capture.core.analysis.KnowledgeType
import com.ultron.capture.core.taxonomy.CategoryRef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class ProvidersTest {
    private lateinit var server: MockWebServer
    private val secret = "sk-test-SECRET-1234567890"

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun base() = server.url("/v1").toString().trimEnd('/')
    private fun cfg(type: ProviderType) = ProviderConfig(type, baseUrl = base(), apiKey = secret, chatModel = "m1", embeddingModel = "e1")
    private val req = ChatRequest("sys", listOf(ChatMessage(ChatMessage.Role.USER, "hello")), jsonMode = true)

    @Test fun openAiChatAndEmbeddings() = runTest {
        server.enqueue(MockResponse().setBody("""{"model":"m1","choices":[{"message":{"content":"{\"ok\":true}"}}],"usage":{"prompt_tokens":12,"completion_tokens":3}}"""))
        server.enqueue(MockResponse().setBody("""{"data":[{"index":1,"embedding":[0,1]},{"index":0,"embedding":[1,0]}]}"""))
        val p = ProviderFactory.create(cfg(ProviderType.OPENAI))
        val r = p.chat(req)
        assertEquals("{\"ok\":true}", r.text); assertEquals(12, r.inputTokens)
        val sent = server.takeRequest()
        assertEquals("/v1/chat/completions", sent.path)
        assertEquals("Bearer $secret", sent.getHeader("Authorization"))
        val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
        assertEquals("system", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("json_object", body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val v = p.embed(listOf("a", "b"))
        assertEquals(listOf(1f, 0f), v[0].toList())
    }

    @Test fun anthropicMessagesFormat() = runTest {
        server.enqueue(MockResponse().setBody("""{"model":"claude-x","content":[{"type":"text","text":"hi"}],"usage":{"input_tokens":5,"output_tokens":1}}"""))
        val p = ProviderFactory.create(cfg(ProviderType.ANTHROPIC))
        assertEquals("hi", p.chat(req).text)
        val sent = server.takeRequest()
        assertEquals("/v1/messages", sent.path)
        assertEquals(secret, sent.getHeader("x-api-key"))
        assertEquals("2023-06-01", sent.getHeader("anthropic-version"))
        val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
        assertEquals("sys", body["system"]!!.jsonPrimitive.content)
        assertFalse(p.supportsEmbeddings)
    }

    @Test fun geminiGenerateContentFormat() = runTest {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"thinking","thought":true},{"text":"answer"}]}}],"usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":2}}"""))
        server.enqueue(MockResponse().setBody("""{"embeddings":[{"values":[0.5,0.5]}]}"""))
        val p = ProviderFactory.create(cfg(ProviderType.GEMINI))
        assertEquals("answer", p.chat(req).text)
        val sent = server.takeRequest()
        assertEquals("/v1/models/m1:generateContent", sent.path)
        assertEquals(secret, sent.getHeader("x-goog-api-key"))
        assertFalse(sent.requestUrl.toString().contains(secret)) // key never in URL
        val body = Json.parseToJsonElement(sent.body.readUtf8()).jsonObject
        assertEquals("application/json", body["generationConfig"]!!.jsonObject["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals(1, p.embed(listOf("x")).size)
        assertEquals("/v1/models/e1:batchEmbedContents", server.takeRequest().path)
    }

    @Test fun errorsAreMappedAndRedacted() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Invalid key $secret"}}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("oops"))
        val p = ProviderFactory.create(cfg(ProviderType.OPENAI))
        val kinds = (1..3).map { try { p.chat(req); fail(); null } catch (e: AiException) { assertFalse(e.message!!.contains(secret)); e.kind } }
        assertEquals(listOf(AiException.Kind.AUTH, AiException.Kind.RATE_LIMIT, AiException.Kind.SERVER), kinds)
    }

    @Test fun configValidation() {
        try { ProviderFactory.create(ProviderConfig(ProviderType.OPENAI, apiKey = "")); fail() } catch (e: AiException) { assertEquals(AiException.Kind.NOT_CONFIGURED, e.kind) }
        try { ProviderFactory.create(ProviderConfig(ProviderType.LOCAL, baseUrl = "http://example.com/v1")); fail() } catch (e: AiException) { assertEquals(AiException.Kind.INVALID_ENDPOINT, e.kind) }
        assertFalse(ProviderConfig(ProviderType.OPENAI, apiKey = secret).toString().contains(secret))
    }

    @Test fun endpointPolicy() {
        assertNull(EndpointPolicy.validate("https://api.openai.com/v1"))
        assertNull(EndpointPolicy.validate("http://192.168.1.20:11434/v1"))
        assertNull(EndpointPolicy.validate("http://localhost:1234/v1"))
        assertNull(EndpointPolicy.validate("http://100.101.1.2:8787/v1"))
        assertNull(EndpointPolicy.validate("http://desktop.local:11434/v1"))
        assertTrue(EndpointPolicy.validate("http://8.8.8.8/v1") != null)
        assertTrue(EndpointPolicy.validate("ftp://x") != null)
        assertTrue(EndpointPolicy.validate("https://user:pass@host/v1") != null)
    }

    @Test fun jsonExtraction() {
        assertEquals("1", AiJson.extractObject("```json\n{\"a\":1}\n```")!!["a"]!!.jsonPrimitive.content)
        assertEquals("x}", AiJson.extractObject("Sure! Here it is: {\"a\":\"x}\"} hope that helps")!!["a"]!!.jsonPrimitive.content)
        assertNull(AiJson.extractObject("no json here"))
    }
}

class AiAnalyzerTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val text = "Compared Qwen 2.5 7B with Llama 3.1 8B in Ollama. Need to write up results by Friday. I think Qwen is better at code."
    private val ctx = AnalysisContext(
        today,
        listOf(CategoryRef("Artificial Intelligence"), CategoryRef("Local LLMs", "Artificial Intelligence")),
        listOf(RelatedCandidate(42, "Local LLM comparison", "Llama vs Mistral", listOf("llm"), "Artificial Intelligence")),
    )

    private fun run(json: String) = FakeProvider(json).let { p -> kotlinx.coroutines.runBlocking { AiAnalyzer(p).analyze(text, ctx) } }

    @Test fun validResponseIsAccepted() {
        val a = run(
            """{"title":"Qwen vs Llama local comparison","summary":"Compared two local models.","category":"artificial intelligence","subcategory":"local llms",
               "tags":["LLM","#ollama","qwen"],"primary_type":"research","types":["opinion","task"],"key_points":["Qwen 2.5 7B vs Llama 3.1 8B"],
               "tasks":[{"text":"write up results","due_date":"2026-12-04"}],"dates":[{"date":"2026-12-04","source_text":"by Friday","is_deadline":true}],
               "related":[{"id":42,"reason":"Earlier comparison"}],"caveats":["I think Qwen is better at code"],"importance":2,"confidence":0.9}""",
        )
        assertEquals("Artificial Intelligence", a.category)
        assertEquals("Local LLMs", a.subcategory)
        assertEquals(listOf("llm", "ollama", "qwen"), a.tags)
        assertEquals(KnowledgeType.RESEARCH, a.primaryType)
        assertEquals("2026-12-04", a.tasks.single().dueDate)
        assertEquals(42L, a.relations.single().entryId)
        assertEquals(AnalysisSource.AI, a.source)
        assertEquals("fake-model", a.model)
    }

    @Test fun hallucinationsAreDropped() {
        val a = run(
            """{"title":"x title","summary":"s","category":"Cooking","tags":[],
               "tasks":[{"text":"Book flights","due_date":"2027-06-01"}],
               "dates":[{"date":"2027-06-01","source_text":"in June","is_deadline":true}],
               "related":[{"id":999,"reason":"made up"}],"primary_type":"nonsense"}""",
        )
        // Unknown category -> offline choice; invented date phrase dropped; due date not in text dropped; unknown id dropped.
        assertEquals("Artificial Intelligence", a.category)
        assertFalse(a.dates.any { it.date == "2027-06-01" })
        assertNull(a.tasks.single().dueDate)
        assertTrue(a.relations.isEmpty())
        assertTrue(a.tags.isNotEmpty()) // fell back to local tags
    }

    @Test fun subcategoryNameAsCategoryIsMapped() {
        val a = run("""{"title":"t","summary":"s","category":"Local LLMs"}""")
        assertEquals("Artificial Intelligence", a.category)
        assertEquals("Local LLMs", a.subcategory)
    }

    @Test fun nonJsonThrows() {
        try { run("I cannot help with that"); fail() } catch (e: AiException) { assertEquals(AiException.Kind.BAD_RESPONSE, e.kind) }
    }

    @Test fun promptContainsContextAndClipsLongText() {
        val prompt = AiAnalyzer(FakeProvider("{}")).buildPrompt("hello", ctx)
        assertTrue(prompt.contains("TODAY: 2026-12-03"))
        assertTrue(prompt.contains("42 | Local LLM comparison"))
        assertTrue(prompt.contains("<capture>\nhello"))
        val long = "a".repeat(100_000)
        assertTrue(AiAnalyzer.clip(long).length < AiAnalyzer.MAX_PROMPT_CHARS + 200)
    }
}

class AssistantTest {
    private val entries = listOf(
        ContextEntry(1, "RTX 2050 notes", "Technology", "Hardware", "2026-11-01", "FACT", listOf("gpu"), "4GB VRAM laptop GPU", "The RTX 2050 has 4GB VRAM."),
        ContextEntry(2, "Jarvis project", "Projects", "Active Projects", "2026-11-05", "IDEA", listOf("jarvis"), "Voice assistant", "Building Jarvis", listOf("Pick wake word")),
    )

    @Test fun citationsOutsideContextAreRemoved() {
        val (text, ids) = AssistantEngine.extractCitations("Your GPU has 4GB [#1]. Also [#77] and [#2] [#1].", setOf(1, 2))
        assertEquals(listOf(1L, 2L), ids)
        assertFalse(text.contains("#77"))
    }

    @Test fun groundedAnswerUsesProvider() = kotlinx.coroutines.runBlocking {
        val p = FakeProvider("You have an RTX 2050 with 4GB VRAM [#1].")
        val ans = AssistantEngine(p).answer("what gpu do I have", emptyList(), entries, RetrievalPlanner.plan("what gpu do I have"))
        assertTrue(ans.usedAi); assertEquals(listOf(1L), ans.citedIds)
        assertTrue(p.lastRequest!!.messages.last().content.contains("[#1] RTX 2050 notes"))
    }

    @Test fun offlineAnswerListsEntriesWithoutInventing() {
        val plan = RetrievalPlanner.plan("What projects am I currently working on?")
        assertEquals(Intent.PROJECTS, plan.intent)
        val ans = OfflineAssistant.answer("What projects am I currently working on?", entries.drop(1), plan, null)
        assertFalse(ans.usedAi)
        assertTrue(ans.text.contains("Jarvis project") && ans.text.contains("Pick wake word"))
        assertTrue(OfflineAssistant.answer("quantum", emptyList(), RetrievalPlanner.plan("quantum"), null).text.contains("couldn't find"))
    }

    @Test fun plannerIntents() {
        assertEquals(Intent.IDEAS, RetrievalPlanner.plan("Find unfinished ideas").intent)
        assertEquals(Intent.ORGANISE, RetrievalPlanner.plan("Organise my existing vault better").intent)
        assertEquals(Intent.GAPS, RetrievalPlanner.plan("Identify knowledge gaps in machine learning").intent)
        assertEquals(Intent.PLAN, RetrievalPlanner.plan("Turn my notes into an actionable plan").intent)
        val p = RetrievalPlanner.plan("Summarise everything I've saved about Python")
        assertEquals(Intent.SUMMARY, p.intent)
        assertTrue(p.searchQuery.contains("python"))
        assertEquals("local ai models", RetrievalPlanner.plan("What do I know about local AI models?").searchQuery)
    }
}

class FakeProvider(private val reply: String) : com.ultron.capture.core.ai.AiProvider {
    var lastRequest: ChatRequest? = null
    override val config = ProviderConfig(ProviderType.OPENAI, apiKey = "k")
    override val supportsEmbeddings = false
    override suspend fun chat(request: ChatRequest): com.ultron.capture.core.ai.ChatResult {
        lastRequest = request
        return com.ultron.capture.core.ai.ChatResult(reply, "fake-model", 10, 5)
    }
    override suspend fun embed(texts: List<String>): List<FloatArray> = throw AiException(AiException.Kind.NOT_CONFIGURED, "no")
    override suspend fun listModels() = listOf("fake-model")
}
