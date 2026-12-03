package com.ultron.capture.core.graph

import com.ultron.capture.core.search.LocalEmbedder
import com.ultron.capture.core.search.SearchDoc
import com.ultron.capture.core.search.Vectors
import com.ultron.capture.core.text.TextNormalizer
import com.ultron.capture.core.text.Tokenizer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class LinkKind { RELATED, SHARED_TAGS, SAME_PROJECT, DUPLICATE, AI_SUGGESTED, MANUAL }

data class Connection(val targetId: Long, val score: Double, val kind: LinkKind, val reason: String)

/** Discovers relationships between entries. All reasons are derived from real overlap. */
class ConnectionEngine(
    private val minScore: Double = 0.3,
    private val maxLinks: Int = 8,
) {

    fun shingles(text: String, n: Int = 3): Set<Long> {
        val words = Tokenizer.tokenize(text)
        if (words.size < n) return setOf(TextNormalizer.fnv1a64(words.joinToString(" ")))
        return words.windowed(n).map { TextNormalizer.fnv1a64(it.joinToString(" ")) }.toSet()
    }

    fun jaccard(a: Set<*>, b: Set<*>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }
        return inter.toDouble() / (a.size + b.size - inter)
    }

    /** Near-duplicate check based on word 3-gram overlap. */
    fun isDuplicate(a: String, b: String, threshold: Double = 0.8): Boolean {
        if (TextNormalizer.normalizeForHash(a) == TextNormalizer.normalizeForHash(b)) return true
        val sa = shingles(a); val sb = shingles(b)
        return jaccard(sa, sb) >= threshold
    }

    fun findConnections(target: SearchDoc, others: List<SearchDoc>): List<Connection> {
        val targetVec = LocalEmbedder.embed(docText(target))
        val targetTags = target.tags.map { it.lowercase() }.toSet()
        val targetShingles = shingles(target.body)
        return others.asSequence().filter { it.id != target.id }.mapNotNull { other ->
            val otherTags = other.tags.map { it.lowercase() }.toSet()
            val shared = targetTags intersect otherTags
            val local = Vectors.cosine(targetVec, LocalEmbedder.embed(docText(other))).toDouble()
            val ai = if (target.aiEmbedding != null && other.aiEmbedding != null && target.aiEmbedding.size == other.aiEmbedding.size)
                Vectors.cosine(target.aiEmbedding, other.aiEmbedding).toDouble() else null
            val sameProject = target.projectName != null && target.projectName.equals(other.projectName, ignoreCase = true)
            val dup = jaccard(targetShingles, shingles(other.body)) >= 0.8 ||
                TextNormalizer.normalizeForHash(target.body) == TextNormalizer.normalizeForHash(other.body)
            if (dup) return@mapNotNull Connection(other.id, 1.0, LinkKind.DUPLICATE, "Possible duplicate: nearly identical text")

            val tagScore = if (shared.isEmpty()) 0.0 else min(1.0, shared.size / 3.0)
            var score = if (ai != null) 0.35 * local + 0.25 * tagScore + 0.4 * ((ai - 0.3).coerceAtLeast(0.0) / 0.7)
            else 0.6 * local + 0.4 * tagScore
            if (sameProject) score += 0.35
            if (target.category != null && target.category == other.category && target.subcategory != null && target.subcategory == other.subcategory) score += 0.05
            if (score < minScore) return@mapNotNull null

            val kind = when {
                sameProject -> LinkKind.SAME_PROJECT
                shared.size >= 2 && tagScore >= local -> LinkKind.SHARED_TAGS
                else -> LinkKind.RELATED
            }
            val reason = buildString {
                if (sameProject) append("Same project: ${target.projectName}")
                if (shared.isNotEmpty()) { if (isNotEmpty()) append(" · "); append("Shared tags: ${shared.take(4).joinToString(", ")}") }
                val pct = ((ai ?: local) * 100).toInt()
                if (isEmpty() || pct >= 40) { if (isNotEmpty()) append(" · "); append("Similar content ($pct%)") }
            }
            Connection(other.id, min(score, 0.99), kind, reason)
        }.sortedByDescending { it.score }.take(maxLinks).toList()
    }

    private fun docText(d: SearchDoc) = "${d.title}\n${d.tags.joinToString(" ")}\n${d.summary}\n${d.body}"
}

data class GraphNode(val id: Long, val label: String, val group: String, val weight: Int)
data class GraphEdge(val from: Long, val to: Long, val strength: Double, val kind: LinkKind)
data class NodePosition(val id: Long, val x: Float, val y: Float)

/** Deterministic Fruchterman–Reingold force-directed layout. */
object GraphLayout {
    fun layout(nodes: List<GraphNode>, edges: List<GraphEdge>, iterations: Int = 300, size: Float = 1000f): Map<Long, NodePosition> {
        if (nodes.isEmpty()) return emptyMap()
        val n = nodes.size
        val index = nodes.withIndex().associate { it.value.id to it.index }
        val xs = FloatArray(n); val ys = FloatArray(n)
        // Seed positions on a spiral, grouped by category so clusters start together.
        val groups = nodes.map { it.group }.distinct()
        nodes.forEachIndexed { i, node ->
            val g = groups.indexOf(node.group)
            val angle = (g.toDouble() / groups.size) * 2 * Math.PI + i * 0.37
            val r = size * 0.15 + (i % 17) * size * 0.02
            xs[i] = (size / 2 + r * cos(angle)).toFloat(); ys[i] = (size / 2 + r * sin(angle)).toFloat()
        }
        val area = size * size
        val k = sqrt(area / n) * 0.75f
        var temp = size / 10f
        val dx = FloatArray(n); val dy = FloatArray(n)
        val validEdges = edges.mapNotNull { e -> val a = index[e.from]; val b = index[e.to]; if (a == null || b == null || a == b) null else Triple(a, b, e.strength) }
        repeat(iterations) {
            dx.fill(0f); dy.fill(0f)
            for (i in 0 until n) for (j in i + 1 until n) {
                var ddx = xs[i] - xs[j]; var ddy = ys[i] - ys[j]
                var dist = sqrt(ddx * ddx + ddy * ddy)
                if (dist < 0.01f) { ddx = 0.01f * ((i % 3) - 1 + 0.5f); ddy = 0.01f; dist = 0.02f }
                val force = k * k / dist
                dx[i] += ddx / dist * force; dy[i] += ddy / dist * force
                dx[j] -= ddx / dist * force; dy[j] -= ddy / dist * force
            }
            for ((a, b, s) in validEdges) {
                val ddx = xs[a] - xs[b]; val ddy = ys[a] - ys[b]
                val dist = max(0.01f, sqrt(ddx * ddx + ddy * ddy))
                val force = dist * dist / k * (0.5f + s.toFloat())
                dx[a] -= ddx / dist * force; dy[a] -= ddy / dist * force
                dx[b] += ddx / dist * force; dy[b] += ddy / dist * force
            }
            for (i in 0 until n) {
                // gentle gravity keeps disconnected nodes on screen
                dx[i] += (size / 2 - xs[i]) * 0.02f * k / 10f
                dy[i] += (size / 2 - ys[i]) * 0.02f * k / 10f
                val disp = max(0.01f, sqrt(dx[i] * dx[i] + dy[i] * dy[i]))
                xs[i] += dx[i] / disp * min(disp, temp)
                ys[i] += dy[i] / disp * min(disp, temp)
            }
            temp = max(1f, temp * 0.98f)
        }
        return nodes.indices.associate { i -> nodes[i].id to NodePosition(nodes[i].id, xs[i], ys[i]) }
    }
}
