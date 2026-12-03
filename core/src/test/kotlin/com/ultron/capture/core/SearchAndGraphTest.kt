package com.ultron.capture.core

import com.ultron.capture.core.graph.ConnectionEngine
import com.ultron.capture.core.graph.GraphEdge
import com.ultron.capture.core.graph.GraphLayout
import com.ultron.capture.core.graph.GraphNode
import com.ultron.capture.core.graph.LinkKind
import com.ultron.capture.core.review.ResurfaceTestHelper
import com.ultron.capture.core.search.LocalEmbedder
import com.ultron.capture.core.search.SearchDoc
import com.ultron.capture.core.search.SearchEngine
import com.ultron.capture.core.search.SearchFilters
import com.ultron.capture.core.search.SortMode
import com.ultron.capture.core.search.Vectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineTest {
    private val docs = listOf(
        SearchDoc(1, "Laptop specs", "My ASUS TUF has an RTX 2050 with 4GB and a Ryzen 5 7535HS.", tags = listOf("hardware"), category = "Technology", createdAt = 1000, refCount = 1),
        SearchDoc(2, "Sourdough recipe", "Mix flour, water and starter. Bake at 230C for 40 minutes.", tags = listOf("recipe"), category = "Personal", createdAt = 2000, favorite = true),
        SearchDoc(3, "Python venv", "Always use python -m venv for isolated dependencies.", tags = listOf("python"), category = "Programming", createdAt = 3000, refCount = 5),
        SearchDoc(4, "Local LLM benchmarks", "Llama 3.1 8B Q4 runs at 25 tokens/s on the RTX 2050 using Ollama.", tags = listOf("llm", "ollama"), category = "Artificial Intelligence", createdAt = 4000),
    )
    private val engine = SearchEngine(docs)

    @Test fun semanticGraphicsCardFindsRtx() {
        val hits = engine.search("my laptop graphics card")
        assertTrue(hits.isNotEmpty())
        assertEquals(1L, hits.first().doc.id)
        assertFalse(hits.any { it.doc.id == 2L })
    }

    @Test fun conceptSearchLanguageModel() {
        val hits = engine.search("language model speed")
        assertEquals(4L, hits.first().doc.id)
    }

    @Test fun exactKeyword() {
        assertEquals(3L, engine.search("venv").first().doc.id)
    }

    @Test fun filters() {
        assertEquals(listOf(2L), engine.search("", SearchFilters(favoritesOnly = true)).map { it.doc.id })
        assertEquals(listOf(3L), engine.search("", SearchFilters(categories = setOf("programming"))).map { it.doc.id })
        assertEquals(listOf(4L), engine.search("", SearchFilters(tags = setOf("OLLAMA"))).map { it.doc.id })
        assertEquals(setOf(2L, 3L), engine.search("", SearchFilters(fromMillis = 1500, toMillis = 3500)).map { it.doc.id }.toSet())
    }

    @Test fun sortModes() {
        assertEquals(listOf(4L, 3L, 2L, 1L), engine.search("", sort = SortMode.NEWEST).map { it.doc.id })
        assertEquals(3L, engine.search("", sort = SortMode.MOST_REFERENCED).first().doc.id)
    }

    @Test fun noFalsePositivesForUnrelatedQuery() {
        assertTrue(engine.search("mortgage interest rates").isEmpty())
    }

    @Test fun aiEmbeddingsInfluenceRanking() {
        val withVec = docs.mapIndexed { i, d -> d.copy(aiEmbedding = FloatArray(3) { j -> if (j == i % 3) 1f else 0f }) }
        val e = SearchEngine(withVec)
        val hits = e.search("bread baking", queryAiEmbedding = floatArrayOf(0f, 1f, 0f))
        assertEquals(2L, hits.first().doc.id)
    }

    @Test fun snippetCentresOnMatch() {
        val long = "x ".repeat(200) + "the important keyword appears here " + "y ".repeat(200)
        val s = SearchEngine.snippet(SearchDoc(9, "t", long), setOf("keyword"))
        assertTrue(s.contains("keyword"))
    }

    @Test fun vectorsRoundTrip() {
        val v = LocalEmbedder.embed("graphics card driver update")
        assertEquals(v.toList(), Vectors.fromBytes(Vectors.toBytes(v))!!.toList())
        assertEquals(1f, Vectors.cosine(v, v), 1e-4f)
    }
}

class ConnectionEngineTest {
    private val engine = ConnectionEngine()

    @Test fun relatedNotesConnectWithReason() {
        val target = SearchDoc(10, "Qwen 2.5 7B review", "Qwen 2.5 7B local model via Ollama, fits VRAM on RTX 2050, fast tokens.", tags = listOf("llm", "ollama", "local"), category = "Artificial Intelligence")
        val others = listOf(
            SearchDoc(1, "Local LLM comparison", "Comparing Llama 3.1 8B and Mistral 7B on Ollama with RTX 2050 VRAM limits.", tags = listOf("llm", "ollama", "comparison"), category = "Artificial Intelligence"),
            SearchDoc(2, "Cake", "Chocolate cake with butter and sugar.", tags = listOf("recipe"), category = "Personal"),
        )
        val links = engine.findConnections(target, others)
        assertEquals(listOf(1L), links.map { it.targetId })
        assertTrue(links.first().reason.contains("Shared tags"))
    }

    @Test fun duplicatesDetected() {
        val text = "Remember to rotate the backup drives every Sunday and verify checksums afterwards."
        val links = engine.findConnections(SearchDoc(1, "a", text), listOf(SearchDoc(2, "b", "$text ")))
        assertEquals(LinkKind.DUPLICATE, links.single().kind)
        assertTrue(engine.isDuplicate(text, text.uppercase()))
        assertFalse(engine.isDuplicate(text, "Completely different sentence about gardening tomatoes in summer."))
    }

    @Test fun sameProjectBoost() {
        val a = SearchDoc(1, "Wake word", "Need a wake word engine", projectName = "Jarvis")
        val b = SearchDoc(2, "Voice UI", "Speech synthesis voice choice", projectName = "jarvis")
        val link = engine.findConnections(a, listOf(b)).single()
        assertEquals(LinkKind.SAME_PROJECT, link.kind)
    }

    @Test fun layoutIsDeterministicAndFinite() {
        val nodes = (1L..20L).map { GraphNode(it, "n$it", if (it % 2 == 0L) "A" else "B", 1) }
        val edges = (1L..19L).map { GraphEdge(it, it + 1, 0.5, LinkKind.RELATED) }
        val p1 = GraphLayout.layout(nodes, edges)
        val p2 = GraphLayout.layout(nodes, edges)
        assertEquals(p1, p2)
        assertTrue(p1.values.all { it.x.isFinite() && it.y.isFinite() })
        // connected neighbours end up closer than the average pair
        val d = { a: Long, b: Long -> val pa = p1[a]!!; val pb = p1[b]!!; Math.hypot((pa.x - pb.x).toDouble(), (pa.y - pb.y).toDouble()) }
        assertTrue(d(1, 2) < d(1, 15))
    }

    @Test fun resurfacingIsStablePerDay() {
        ResurfaceTestHelper.assertStable()
    }
}
