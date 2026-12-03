package com.ultron.capture.core.ai

import com.ultron.capture.core.analysis.Analysis
import com.ultron.capture.core.analysis.AnalysisSource
import com.ultron.capture.core.analysis.ExtractedDate
import com.ultron.capture.core.analysis.ExtractedTask
import com.ultron.capture.core.analysis.KnowledgeType
import com.ultron.capture.core.analysis.LocalAnalyzer
import com.ultron.capture.core.analysis.SuggestedRelation
import com.ultron.capture.core.taxonomy.CategoryRef
import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.core.text.TextNormalizer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import com.ultron.capture.core.text.Coverage
import java.time.LocalDate

data class RelatedCandidate(val id: Long, val title: String, val summary: String, val tags: List<String>, val category: String?)

data class AnalysisContext(
    val today: LocalDate,
    val categories: List<CategoryRef>,
    val candidates: List<RelatedCandidate> = emptyList(),
    val manualTitle: String? = null,
)

/**
 * Uses an AI provider to organise a capture, then validates every field against the
 * source text and the vault so that hallucinated dates, links or categories are dropped.
 */
class AiAnalyzer(private val provider: AiProvider, private val local: LocalAnalyzer = LocalAnalyzer()) {

    companion object {
        const val MAX_PROMPT_CHARS = 28_000
        const val ORGANIZE_MAX_CHARS = 5_000

        val SYSTEM_PROMPT = """
            You are the organising engine of ULTRON CAPTURE, a personal knowledge vault.
            You receive one raw capture written or pasted by the user and must organise it.
            Rules:
            - Use ONLY information present in the capture. Never invent facts, dates, names, numbers or tasks.
            - Preserve specifics (versions, model names, numbers, commands, names) in key points; do not over-summarise.
            - Distinguish facts from opinions, ideas, questions, instructions, tasks, research, references,
              personal reflections and technical documentation. Never present speculation or opinion as established fact;
              list such statements under "caveats".
            - Choose "category" strictly from the provided top-level category list.
            - "subcategory" may be an existing subcategory or a short new one (1-3 words) when clearly useful; otherwise null.
            - Dates must be copied with the exact phrase from the capture in "source_text" and resolved relative to TODAY.
            - Only list tasks the capture actually asks for. Do not create tasks from general statements.
            - "related" may only reference ids from the provided candidate list, with a concrete reason.
            - Respond with a single JSON object and nothing else.
        """.trimIndent()

        private val SCHEMA = """
            {
              "title": "concise descriptive title, max 70 chars",
              "summary": "1-3 faithful sentences",
              "category": "one of the top-level categories",
              "subcategory": "string or null",
              "tags": ["up to 8 lowercase tags"],
              "primary_type": "FACT|OPINION|IDEA|QUESTION|INSTRUCTION|TASK|RESEARCH|REFERENCE|REFLECTION|DOCUMENTATION|NOTE",
              "types": ["all applicable types"],
              "key_points": ["up to 8 important points, keeping specifics"],
              "tasks": [{"text": "action", "due_date": "YYYY-MM-DD or null"}],
              "dates": [{"date": "YYYY-MM-DD", "source_text": "exact phrase", "is_deadline": true}],
              "entities": ["people, products, tools, organisations"],
              "importance": 1,
              "project": "project name if the capture belongs to a named project, else null",
              "related": [{"id": 123, "reason": "why it relates"}],
              "caveats": ["statements that are opinion, speculation or unverified"],
              "organized_content": "OPTIONAL (only if requested below): the full capture as clean Markdown",
              "confidence": 0.8
            }
        """.trimIndent()

        fun clip(text: String): String =
            if (text.length <= MAX_PROMPT_CHARS) text
            else text.take(MAX_PROMPT_CHARS - 6_000) + "\n\n[… ${text.length - MAX_PROMPT_CHARS} characters omitted for length …]\n\n" + text.takeLast(5_500)
    }

    fun buildPrompt(text: String, ctx: AnalysisContext): String = buildString {
        appendLine("TODAY: ${ctx.today} (${ctx.today.dayOfWeek})")
        appendLine()
        appendLine("TOP-LEVEL CATEGORIES (choose one):")
        val tops = topLevel(ctx)
        tops.forEach { t ->
            val subs = ctx.categories.filter { it.parent.equals(t, true) }.map { it.name } +
                (DefaultTaxonomy.find(t)?.subcategories?.map { it.name } ?: emptyList())
            appendLine("- $t" + if (subs.isNotEmpty()) " (subcategories: ${subs.distinct().joinToString(", ")})" else "")
        }
        if (ctx.candidates.isNotEmpty()) {
            appendLine()
            appendLine("EXISTING ENTRIES THAT MAY BE RELATED (id | title | category | tags | summary):")
            ctx.candidates.take(12).forEach { c ->
                appendLine("${c.id} | ${c.title} | ${c.category ?: "-"} | ${c.tags.take(6).joinToString(",")} | ${TextNormalizer.truncateAtWord(c.summary, 160)}")
            }
        }
        appendLine()
        appendLine("Return JSON with exactly this shape:")
        appendLine(SCHEMA)
        if (text.length <= ORGANIZE_MAX_CHARS) {
            appendLine("For \"organized_content\": rewrite the WHOLE capture as clean Markdown (headings, lists, code blocks). Keep every fact, number, name, link and command; do not summarise, shorten or add anything.")
        } else {
            appendLine("Omit \"organized_content\" (the capture is too long).")
        }
        appendLine()
        appendLine("<capture>")
        appendLine(clip(text))
        appendLine("</capture>")
    }

    private fun topLevel(ctx: AnalysisContext): List<String> =
        (DefaultTaxonomy.names + ctx.categories.filter { it.parent == null }.map { it.name }).distinctBy { it.lowercase() }

    suspend fun analyze(text: String, ctx: AnalysisContext): Analysis {
        val baseline = local.analyze(text, ctx.today, ctx.categories, ctx.manualTitle)
        val result = provider.chat(
            ChatRequest(SYSTEM_PROMPT, listOf(ChatMessage(ChatMessage.Role.USER, buildPrompt(text, ctx))), jsonMode = true, maxTokens = if (text.length <= ORGANIZE_MAX_CHARS) 4500 else 2500, temperature = 0.1),
        )
        val obj = AiJson.extractObject(result.text)
            ?: throw AiException(AiException.Kind.BAD_RESPONSE, "Model did not return a JSON object")
        return validate(obj, text, ctx, baseline).copy(provider = provider.config.type.name, model = result.model)
    }

    /** Converts model JSON into a trusted [Analysis], falling back to [baseline] per field. */
    fun validate(obj: JsonObject, text: String, ctx: AnalysisContext, baseline: Analysis): Analysis {
        val normText = TextNormalizer.normalizeForHash(text)
        val tops = topLevel(ctx)

        val rawCategory = obj.s("category")
        val rawSub = obj.s("subcategory")
        var category = tops.firstOrNull { it.equals(rawCategory, true) }
        var sub = rawSub?.let(::cleanName)
        if (category == null && rawCategory != null) {
            // The model sometimes answers with a subcategory name; map it to its parent.
            val asSub = ctx.categories.firstOrNull { it.parent != null && it.name.equals(rawCategory, true) }
                ?: DefaultTaxonomy.categories.flatMap { c -> c.subcategories.map { CategoryRef(it.name, c.name) } }.firstOrNull { it.name.equals(rawCategory, true) }
            if (asSub != null) { category = asSub.parent; sub = sub ?: asSub.name }
        }
        if (category == null) { category = baseline.category; sub = baseline.subcategory }
        if (sub != null && (sub.equals(category, true) || category == DefaultTaxonomy.UNCATEGORIZED)) sub = null
        // Normalise case of an existing subcategory name.
        if (sub != null) {
            val known = ctx.categories.firstOrNull { it.parent.equals(category, true) && it.name.equals(sub, true) }?.name
                ?: DefaultTaxonomy.find(category)?.subcategories?.firstOrNull { it.name.equals(sub, true) }?.name
            sub = known ?: sub
        }

        val tags = obj.list("tags").map { it.lowercase().trim().trimStart('#').replace(Regex("\\s+"), "-") }
            .filter { it.length in 2..30 && it.any(Char::isLetterOrDigit) }.distinct().take(10)
            .ifEmpty { baseline.tags }

        val validatedDates = (obj["dates"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val date = o.s("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            val src = o.s("source_text")?.trim().orEmpty()
            if (src.length < 2 || !normText.contains(TextNormalizer.normalizeForHash(src))) return@mapNotNull null
            ExtractedDate(date.toString(), src, o.b("is_deadline") ?: false)
        }
        val dates = (baseline.dates + validatedDates).distinctBy { it.date + "|" + it.sourceText.lowercase() }
        val allowedDue = dates.map { it.date }.toSet()

        val tasks = (obj["tasks"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject
            val t = (o?.s("text") ?: (el as? JsonPrimitive)?.contentOrNull)?.trim()?.take(200)
            if (t.isNullOrBlank()) return@mapNotNull null
            val due = o?.s("due_date")?.takeIf { it in allowedDue }
            ExtractedTask(t.replaceFirstChar { it.uppercaseChar() }, due)
        }.distinctBy { it.text.lowercase() }.take(25)

        val candidateIds = ctx.candidates.map { it.id }.toSet()
        val relations = (obj["related"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: o.s("id")?.toLongOrNull() ?: return@mapNotNull null
            if (id !in candidateIds) return@mapNotNull null
            SuggestedRelation(id, o.s("reason")?.take(160) ?: "Related according to AI analysis")
        }.distinctBy { it.entryId }

        val primary = KnowledgeType.parse(obj.s("primary_type")) ?: baseline.primaryType
        val types = (listOf(primary) + obj.list("types").mapNotNull { KnowledgeType.parse(it) }).distinct().take(5)

        val title = ctx.manualTitle?.takeIf { it.isNotBlank() }?.trim()
            ?: obj.s("title")?.trim()?.trim('"')?.takeIf { it.length in 2..120 }?.let { TextNormalizer.truncateAtWord(it, 90) }
            ?: baseline.title

        return Analysis(
            title = title,
            summary = obj.s("summary")?.trim()?.takeIf { it.isNotEmpty() }?.take(1200) ?: baseline.summary,
            category = category,
            subcategory = sub,
            tags = tags,
            primaryType = primary,
            types = types,
            keyPoints = obj.list("key_points").map { it.trim() }.filter { it.isNotEmpty() }.take(10).ifEmpty { baseline.keyPoints },
            tasks = tasks,
            dates = dates,
            entities = obj.list("entities").map { it.trim() }.filter { it.length in 2..60 }.distinct().take(15).ifEmpty { baseline.entities },
            importance = ((obj["importance"] as? JsonPrimitive)?.intOrNull ?: baseline.importance).coerceIn(0, 3),
            projectName = obj.s("project")?.trim()?.takeIf { it.length in 2..60 && !it.equals("null", true) } ?: baseline.projectName,
            relations = relations,
            caveats = obj.list("caveats").map { it.trim() }.filter { it.isNotEmpty() }.take(8),
            organizedContent = obj.s("organized_content")?.trim()?.takeIf { text.length <= ORGANIZE_MAX_CHARS && Coverage.isFaithful(text, it) } ?: baseline.organizedContent,
            urls = baseline.urls,
            confidence = ((obj["confidence"] as? JsonPrimitive)?.floatOrNull ?: 0.7f).coerceIn(0f, 1f),
            source = AnalysisSource.AI,
        )
    }

    private fun cleanName(s: String): String? {
        val c = s.replace(Regex("[^\\p{L}\\p{N} &/+\\-]"), "").replace(Regex("\\s+"), " ").trim()
        if (c.isEmpty() || c.equals("null", true) || c.equals("none", true) || c.length > 40) return null
        return TextNormalizer.titleCase(c)
    }

    private fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    private fun JsonObject.b(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.list(key: String): List<String> = when (val v: JsonElement? = this[key]) {
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> v.contentOrNull?.split(',')?.map { it.trim() }.orEmpty()
        else -> emptyList()
    }
}
