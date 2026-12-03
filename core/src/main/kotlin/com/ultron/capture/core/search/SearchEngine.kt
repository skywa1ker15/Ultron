package com.ultron.capture.core.search

import com.ultron.capture.core.text.Tokenizer
import kotlin.math.ln

data class SearchDoc(
    val id: Long,
    val title: String,
    val body: String,
    val summary: String = "",
    val tags: List<String> = emptyList(),
    val category: String? = null,
    val subcategory: String? = null,
    val type: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = createdAt,
    val favorite: Boolean = false,
    val refCount: Int = 0,
    val projectName: String? = null,
    /** Embedding from the configured AI provider, if one was computed. */
    val aiEmbedding: FloatArray? = null,
    val aiEmbeddingModel: String? = null,
) {
    override fun equals(other: Any?) = other is SearchDoc && other.id == id && other.updatedAt == updatedAt
    override fun hashCode() = id.hashCode() * 31 + updatedAt.hashCode()
}

data class SearchFilters(
    val categories: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    val types: Set<String> = emptySet(),
    val fromMillis: Long? = null,
    val toMillis: Long? = null,
    val favoritesOnly: Boolean = false,
) {
    val isEmpty get() = categories.isEmpty() && tags.isEmpty() && types.isEmpty() && fromMillis == null && toMillis == null && !favoritesOnly
}

enum class SortMode { RELEVANCE, NEWEST, OLDEST, RECENTLY_UPDATED, MOST_REFERENCED, TITLE_AZ, TITLE_ZA }

data class SearchHit(
    val doc: SearchDoc,
    val score: Double,
    val lexicalScore: Double,
    val semanticScore: Double,
    val matchedTerms: Set<String>,
    val snippet: String,
    /** True when the hit was found by meaning rather than shared words. */
    val semanticOnly: Boolean,
)

/**
 * Hybrid retrieval: BM25 over weighted fields + concept expansion + vector similarity
 * (offline hashed vectors always, provider embeddings when available).
 */
class SearchEngine(docs: List<SearchDoc>) {

    private class Indexed(
        val doc: SearchDoc,
        val tf: Map<String, Double>,
        val length: Double,
        val localVec: FloatArray,
        val lowerTags: Set<String>,
    )

    private val indexed: List<Indexed> = docs.map { d ->
        val tf = HashMap<String, Double>()
        fun addField(text: String, w: Double) = Tokenizer.terms(text).forEach { tf.merge(it, w, Double::plus) }
        addField(d.title, 3.0)
        addField(d.tags.joinToString(" "), 2.5)
        addField(d.summary, 1.2)
        addField(d.body, 1.0)
        listOfNotNull(d.category, d.subcategory, d.projectName).forEach { addField(it, 1.5) }
        Indexed(d, tf, tf.values.sum().coerceAtLeast(1.0), LocalEmbedder.embed("${d.title}\n${d.tags.joinToString(" ")}\n${d.summary}\n${d.body}"), d.tags.map { it.lowercase() }.toSet())
    }
    private val avgLen = if (indexed.isEmpty()) 1.0 else indexed.sumOf { it.length } / indexed.size
    private val df: Map<String, Int> = HashMap<String, Int>().also { m -> indexed.forEach { i -> i.tf.keys.forEach { m.merge(it, 1, Int::plus) } } }

    val size get() = indexed.size

    fun allTags(): List<Pair<String, Int>> =
        indexed.flatMap { it.doc.tags }.groupingBy { it.lowercase() }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }

    private fun idf(term: String): Double {
        val n = df[term] ?: 0
        return ln(1.0 + (indexed.size - n + 0.5) / (n + 0.5))
    }

    private fun passes(d: SearchDoc, f: SearchFilters, lowerTags: Set<String>): Boolean {
        if (f.favoritesOnly && !d.favorite) return false
        if (f.categories.isNotEmpty() && f.categories.none { it.equals(d.category, true) || it.equals(d.subcategory, true) }) return false
        if (f.tags.isNotEmpty() && f.tags.none { it.lowercase() in lowerTags }) return false
        if (f.types.isNotEmpty() && f.types.none { it.equals(d.type, true) }) return false
        if (f.fromMillis != null && d.createdAt < f.fromMillis) return false
        if (f.toMillis != null && d.createdAt > f.toMillis) return false
        return true
    }

    fun search(
        query: String,
        filters: SearchFilters = SearchFilters(),
        sort: SortMode = SortMode.RELEVANCE,
        queryAiEmbedding: FloatArray? = null,
        limit: Int = 100,
    ): List<SearchHit> {
        val candidates = indexed.filter { passes(it.doc, filters, it.lowerTags) }
        val qTerms = Tokenizer.terms(query).distinct()
        if (qTerms.isEmpty()) {
            return sortHits(candidates.map { SearchHit(it.doc, 0.0, 0.0, 0.0, emptySet(), snippet(it.doc, emptySet()), false) }, sort).take(limit)
        }
        val expansion = ConceptExpander.expand(qTerms, query)
        val weighted = qTerms.associateWith { 1.0 } + expansion
        val qVec = LocalEmbedder.embed(query)
        val k1 = 1.2; val b = 0.75

        val raw = candidates.map { ix ->
            var lex = 0.0
            val matched = mutableSetOf<String>()
            for ((term, qw) in weighted) {
                val f = ix.tf[term] ?: continue
                matched += term
                lex += qw * idf(term) * (f * (k1 + 1)) / (f + k1 * (1 - b + b * ix.length / avgLen))
            }
            val local = Vectors.cosine(qVec, ix.localVec).toDouble().coerceAtLeast(0.0)
            val ai = if (queryAiEmbedding != null && ix.doc.aiEmbedding != null) Vectors.cosine(queryAiEmbedding, ix.doc.aiEmbedding).toDouble() else null
            val exactMatches = matched.count { it in qTerms }
            Raw(ix, lex, local, ai, matched, exactMatches)
        }
        val maxLex = raw.maxOfOrNull { it.lex }?.takeIf { it > 0 } ?: 1.0
        val hits = raw.mapNotNull { r ->
            val lexN = r.lex / maxLex
            val coverage = r.exact.toDouble() / qTerms.size
            val score = if (r.ai != null) 0.35 * lexN + 0.1 * coverage + 0.15 * r.local + 0.4 * ((r.ai - 0.2).coerceAtLeast(0.0) / 0.8)
            else 0.5 * lexN + 0.15 * coverage + 0.35 * r.local
            val semanticStrong = r.local >= 0.22 || (r.ai != null && r.ai >= 0.6)
            if (r.lex <= 0.0 && !semanticStrong) return@mapNotNull null
            SearchHit(r.ix.doc, score, lexN, r.ai ?: r.local, r.matched, snippet(r.ix.doc, r.matched), r.lex <= 0.0)
        }
        val top = hits.maxOfOrNull { it.score } ?: 0.0
        val kept = hits.filter { it.score >= top * 0.2 && it.score > 0.05 }
        return sortHits(kept, sort).take(limit)
    }

    private class Raw(val ix: Indexed, val lex: Double, val local: Double, val ai: Double?, val matched: Set<String>, val exact: Int)

    private fun sortHits(hits: List<SearchHit>, sort: SortMode): List<SearchHit> = when (sort) {
        SortMode.RELEVANCE -> hits.sortedWith(compareByDescending<SearchHit> { it.score }.thenByDescending { it.doc.createdAt })
        SortMode.NEWEST -> hits.sortedByDescending { it.doc.createdAt }
        SortMode.OLDEST -> hits.sortedBy { it.doc.createdAt }
        SortMode.RECENTLY_UPDATED -> hits.sortedByDescending { it.doc.updatedAt }
        SortMode.MOST_REFERENCED -> hits.sortedWith(compareByDescending<SearchHit> { it.doc.refCount }.thenByDescending { it.score })
        SortMode.TITLE_AZ -> hits.sortedBy { it.doc.title.lowercase() }
        SortMode.TITLE_ZA -> hits.sortedByDescending { it.doc.title.lowercase() }
    }

    /** Vectors used by the connection engine; exposed to avoid re-embedding. */
    fun localVector(id: Long): FloatArray? = indexed.firstOrNull { it.doc.id == id }?.localVec

    internal fun indexedDocs(): List<Pair<SearchDoc, FloatArray>> = indexed.map { it.doc to it.localVec }

    companion object {
        fun snippet(doc: SearchDoc, matched: Set<String>, width: Int = 180): String {
            val body = doc.body.replace(Regex("\\s+"), " ").trim()
            if (body.length <= width) return body
            val lower = body.lowercase()
            val pos = matched.asSequence().filter { it.length > 2 }.map { lower.indexOf(it.take(6)) }.filter { it >= 0 }.minOrNull()
                ?: return body.take(width).trimEnd() + "…"
            val start = (pos - width / 3).coerceAtLeast(0)
            val end = (start + width).coerceAtMost(body.length)
            return (if (start > 0) "…" else "") + body.substring(start, end).trim() + (if (end < body.length) "…" else "")
        }
    }
}
