package com.ultron.capture.core.ai

import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.core.text.TextNormalizer

data class ContextEntry(
    val id: Long,
    val title: String,
    val category: String?,
    val subcategory: String?,
    val date: String,
    val type: String?,
    val tags: List<String>,
    val summary: String,
    val content: String,
    val openTasks: List<String> = emptyList(),
)

data class AssistantAnswer(
    val text: String,
    val citedIds: List<Long>,
    val usedAi: Boolean,
    val model: String? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
)

enum class Intent { GENERAL, PROJECTS, TASKS, IDEAS, ORGANISE, GAPS, PLAN, CONNECTIONS, SUMMARY }

data class RetrievalPlan(
    val intent: Intent,
    val searchQuery: String,
    val categoryHints: Set<String> = emptySet(),
    val typeHints: Set<String> = emptySet(),
    val includeOpenTasks: Boolean = false,
    val includeVaultStats: Boolean = false,
    val limit: Int = 12,
)

/** Decides how to retrieve vault context for a question. */
object RetrievalPlanner {
    private val filler = Regex(
        """\b(what|do|i|know|about|have|saved|save|summari[sz]e|everything|all|my|me|tell|show|find|information|info|any|anything|the|a|an|of|on|is|are|there|can|you|please|which|that|been|learned|learnt|notes?|regarding|related|to|in|vault|give|list|current|currently)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun plan(question: String): RetrievalPlan {
        val q = question.lowercase()
        val core = filler.replace(q, " ").replace(Regex("[^\\p{L}\\p{N}+#. -]"), " ").replace(Regex("\\s+"), " ").trim()
        return when {
            Regex("""\bprojects?\b""").containsMatchIn(q) && Regex("""working on|current|active|what|list|my""").containsMatchIn(q) && core.replace(Regex("\\b(projects?|working|active|ongoing|doing|right|now|am|currently)\\b"), "").isBlank() ->
                RetrievalPlan(Intent.PROJECTS, "", setOf(DefaultTaxonomy.PROJECTS), includeOpenTasks = true, limit = 20)
            Regex("""\b(unfinished|open|pending|outstanding)\b.*\bideas?\b|\bideas?\b.*\b(unfinished|not started|pending)\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.IDEAS, core.replace(Regex("\\b(unfinished|open|pending|ideas?)\\b"), "").trim(), setOf(DefaultTaxonomy.IDEAS), setOf("IDEA"), limit = 20)
            Regex("""\b(tasks?|to-?dos?|due|deadlines?|overdue)\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.TASKS, core.replace(Regex("\\b(tasks?|to-?dos?|due|deadlines?|overdue|unfinished|open|pending)\\b"), "").trim(), includeOpenTasks = true, limit = 15)
            Regex("""\borgani[sz]e|reorgani[sz]e|clean ?up|tidy|restructure\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.ORGANISE, "", setOf(DefaultTaxonomy.UNCATEGORIZED), includeVaultStats = true, limit = 15)
            Regex("""\bgaps?\b|\bmissing\b|\bwhat (else )?should i learn\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.GAPS, core.replace(Regex("\\b(knowledge|gaps?|identify|missing|subject)\\b"), "").trim(), includeVaultStats = true, limit = 15)
            Regex("""\b(plan|roadmap|action ?plan|steps|turn .* into)\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.PLAN, core.replace(Regex("\\b(turn|into|actionable|action|plan|roadmap|steps|make)\\b"), "").trim(), includeOpenTasks = true, limit = 14)
            Regex("""\bconnect(ion|ions|ed)?\b|\brelat(e|ed|ion|ionship)\b|\bbetween\b""").containsMatchIn(q) ->
                RetrievalPlan(Intent.CONNECTIONS, core.replace(Regex("\\b(connections?|connected|exist|between|relationships?|related|ideas?|these|two|and)\\b"), " ").trim(), limit = 14)
            Regex("""\bsummar|overview|what have i learn""").containsMatchIn(q) ->
                RetrievalPlan(Intent.SUMMARY, core, limit = 16)
            else -> RetrievalPlan(Intent.GENERAL, core.ifBlank { q }, limit = 12)
        }
    }
}

/** Grounded conversational assistant: answers only from retrieved vault entries. */
class AssistantEngine(private val provider: AiProvider?) {

    companion object {
        const val CONTEXT_BUDGET = 26_000
        private val citation = Regex("""\[#(\d+)]""")

        val SYSTEM_PROMPT = """
            You are ULTRON, the assistant inside the user's personal knowledge vault (ULTRON CAPTURE).
            You are given VAULT ENTRIES retrieved from the user's own saved notes.
            Rules:
            - Answer ONLY from the vault entries. Cite every statement drawn from an entry with its id like [#12].
            - If the entries do not contain the answer, say clearly that nothing relevant is saved, and suggest what to capture.
            - Never invent facts, entries, dates or ids. Do not cite ids that are not in the list.
            - Keep the user's distinctions: label opinions, ideas and speculation as such, not as facts.
            - When asked for plans, gaps or reorganisation, base them on the entries; any general advice not from the vault
              must be explicitly marked "(general suggestion — not from your vault)".
            - Be concise and well structured. Use short headings or bullet points when helpful.
        """.trimIndent()

        fun formatContext(entries: List<ContextEntry>, stats: String?): String = buildString {
            if (stats != null) { appendLine("VAULT OVERVIEW:"); appendLine(stats); appendLine() }
            appendLine("VAULT ENTRIES (${entries.size}):")
            var used = length
            for (e in entries) {
                val path = listOfNotNull(e.category, e.subcategory).joinToString(" › ")
                val header = "[#${e.id}] ${e.title} — $path — ${e.date}" + (e.type?.let { " — type: $it" } ?: "") +
                    (if (e.tags.isNotEmpty()) " — tags: ${e.tags.joinToString(", ")}" else "")
                val remaining = CONTEXT_BUDGET - used
                if (remaining < 400) break
                val contentBudget = minOf(1800, remaining - header.length - e.summary.length - 100).coerceAtLeast(200)
                val block = buildString {
                    appendLine(header)
                    if (e.summary.isNotBlank()) appendLine("Summary: ${e.summary}")
                    if (e.openTasks.isNotEmpty()) appendLine("Open tasks: ${e.openTasks.joinToString("; ")}")
                    appendLine("Content: ${TextNormalizer.truncateAtWord(e.content, contentBudget)}")
                    appendLine()
                }
                append(block); used += block.length
            }
        }

        fun extractCitations(text: String, allowed: Set<Long>): Pair<String, List<Long>> {
            val cited = mutableListOf<Long>()
            val cleaned = citation.replace(text) { m ->
                val id = m.groupValues[1].toLong()
                if (id in allowed) { if (id !in cited) cited += id; m.value } else ""
            }
            return cleaned.replace(Regex(" +([.,;])"), "$1") to cited
        }
    }

    suspend fun answer(
        question: String,
        history: List<ChatMessage>,
        entries: List<ContextEntry>,
        plan: RetrievalPlan,
        vaultStats: String? = null,
    ): AssistantAnswer {
        val p = provider ?: return OfflineAssistant.answer(question, entries, plan, vaultStats)
        val context = formatContext(entries, vaultStats)
        val userTurn = "$context\nQUESTION: $question"
        val trimmedHistory = history.takeLast(6).map { ChatMessage(it.role, TextNormalizer.truncateAtWord(it.content, 1500)) }
        val result = p.chat(ChatRequest(SYSTEM_PROMPT, trimmedHistory + ChatMessage(ChatMessage.Role.USER, userTurn), maxTokens = 1800, temperature = 0.3))
        val (text, cited) = extractCitations(result.text.trim(), entries.map { it.id }.toSet())
        return AssistantAnswer(text, cited, usedAi = true, model = result.model, inputTokens = result.inputTokens, outputTokens = result.outputTokens)
    }
}

/** Retrieval-only answers used when no AI provider is available. Never fabricates. */
object OfflineAssistant {
    fun answer(question: String, entries: List<ContextEntry>, plan: RetrievalPlan, stats: String?): AssistantAnswer {
        if (entries.isEmpty()) {
            val body = buildString {
                append("I couldn't find anything in your vault that matches “${TextNormalizer.truncateAtWord(question, 80)}”.")
                if (stats != null) append("\n\n$stats")
                append("\n\n(Offline mode — connect an AI provider in Settings for synthesised answers.)")
            }
            return AssistantAnswer(body, emptyList(), usedAi = false)
        }
        val heading = when (plan.intent) {
            Intent.PROJECTS -> "Projects in your vault"
            Intent.TASKS -> "Open tasks found in your vault"
            Intent.IDEAS -> "Ideas you have saved"
            Intent.ORGANISE -> "Entries that need organising"
            else -> "Most relevant saved entries"
        }
        val body = buildString {
            appendLine("**$heading** (offline mode — showing your saved entries without AI synthesis)")
            appendLine()
            entries.take(plan.limit).forEach { e ->
                val path = listOfNotNull(e.category, e.subcategory).joinToString(" › ")
                appendLine("• **${e.title}** [#${e.id}] — $path, ${e.date}")
                if (e.summary.isNotBlank()) appendLine("  ${TextNormalizer.truncateAtWord(e.summary, 220)}")
                e.openTasks.take(4).forEach { appendLine("  ☐ $it") }
            }
            if (stats != null) { appendLine(); appendLine(stats) }
        }.trim()
        return AssistantAnswer(body, entries.take(plan.limit).map { it.id }, usedAi = false)
    }
}
