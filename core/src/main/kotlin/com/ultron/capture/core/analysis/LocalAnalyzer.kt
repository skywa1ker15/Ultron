package com.ultron.capture.core.analysis

import com.ultron.capture.core.search.ConceptExpander
import com.ultron.capture.core.taxonomy.CategoryRef
import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.core.text.ContentStructurer
import com.ultron.capture.core.text.Sentences
import com.ultron.capture.core.text.Stemmer
import com.ultron.capture.core.text.Stopwords
import com.ultron.capture.core.text.TextNormalizer
import com.ultron.capture.core.text.Tokenizer
import com.ultron.capture.core.text.UrlExtractor
import java.time.LocalDate

/**
 * Deterministic, offline analyser. It never calls a network service and only reports
 * information that is present in the text. Used directly when no AI provider is
 * configured, and as the fallback/validation baseline for AI analysis.
 */
class LocalAnalyzer(
    private val dateExtractor: DateExtractor = DateExtractor(),
    private val taskExtractor: TaskExtractor = TaskExtractor(dateExtractor),
) {

    data class CategoryChoice(val category: String, val subcategory: String?, val confidence: Float)

    fun analyze(
        text: String,
        today: LocalDate,
        existingCategories: List<CategoryRef> = emptyList(),
        manualTitle: String? = null,
    ): Analysis {
        val clean = text.trim()
        val terms = Tokenizer.terms(clean)
        val dates = dateExtractor.extract(clean, today)
        val tasks = taskExtractor.extract(clean, today)
        val types = classifyTypes(clean, tasks)
        val choice = chooseCategory(clean, terms, types, tasks, existingCategories)
        val tags = extractTags(clean, terms)
        val project = detectProject(clean)
        val importance = importanceOf(clean, dates)
        val keyPoints = keyPoints(clean, terms)
        val summary = summarize(clean, terms)
        val title = manualTitle?.takeIf { it.isNotBlank() }?.trim() ?: generateTitle(clean, tags)
        val caveats = speculativeSentences(clean)
        return Analysis(
            title = title,
            summary = summary,
            category = choice.category,
            subcategory = choice.subcategory,
            tags = tags,
            primaryType = types.first(),
            types = types,
            keyPoints = keyPoints,
            tasks = tasks,
            dates = dates,
            entities = extractEntities(clean),
            importance = importance,
            projectName = project,
            caveats = caveats,
            organizedContent = ContentStructurer.structure(clean),
            urls = UrlExtractor.extract(clean),
            confidence = choice.confidence,
            source = AnalysisSource.LOCAL,
        )
    }

    // ---------------------------------------------------------------- title

    fun generateTitle(text: String, tags: List<String> = emptyList()): String {
        val firstLine = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return "Untitled capture"
        if (UrlExtractor.linkShare(text) > 0.8) {
            val urls = UrlExtractor.extract(text)
            val host = urls.firstOrNull()?.let(UrlExtractor::host)
            if (host != null) return "Link: " + host + if (urls.size > 1) " +${urls.size - 1} more" else ""
        }
        val heading = firstLine.trimStart('#', ' ', '*', '-', '>').trim().trimEnd(':')
        val looksLikeHeading = firstLine.startsWith("#") ||
            (heading.length in 3..70 && !heading.endsWith(".") && text.lines().count { it.isNotBlank() } > 1)
        if (looksLikeHeading && heading.isNotBlank()) return TextNormalizer.truncateAtWord(heading.removeSurrounding("**"), 70)
        val firstSentence = Sentences.split(text).firstOrNull()?.trimStart('#', ' ') ?: heading
        if (firstSentence.length <= 70) return firstSentence.trimEnd('.', ':')
        if (tags.size >= 2) return TextNormalizer.titleCase(tags.take(3).joinToString(" · "))
        return TextNormalizer.truncateAtWord(firstSentence, 70)
    }

    // ---------------------------------------------------------------- summary

    fun summarize(text: String, terms: List<String> = Tokenizer.terms(text)): String {
        val flat = text.replace(Regex("```[\\s\\S]*?```"), " [code] ").trim()
        if (flat.length <= 240) return TextNormalizer.truncateAtWord(flat, 240)
        val freq = terms.groupingBy { it }.eachCount()
        val sentences = Sentences.split(flat).filter { it.length > 20 }
        if (sentences.isEmpty()) return TextNormalizer.truncateAtWord(flat, 280)
        val scored = sentences.mapIndexed { i, s ->
            val st = Tokenizer.terms(s)
            val score = if (st.isEmpty()) 0.0 else st.sumOf { (freq[it] ?: 0).toDouble() } / Math.sqrt(st.size.toDouble())
            Triple(i, s, score + if (i == 0) score * 0.5 else 0.0)
        }
        val picked = scored.sortedByDescending { it.third }.take(3).sortedBy { it.first }
        val out = StringBuilder()
        for ((_, s, _) in picked) {
            if (out.length + s.length > 320) break
            if (out.isNotEmpty()) out.append(' ')
            out.append(s.trim().let { if (it.last() in ".!?") it else "$it." })
        }
        return if (out.isEmpty()) TextNormalizer.truncateAtWord(picked.first().second, 300) else out.toString()
    }

    private fun keyPoints(text: String, terms: List<String>): List<String> {
        val bullets = text.lines().mapNotNull { l ->
            Regex("""^\s*(?:[-*+•]|\d+[.)])\s+(.{6,200})$""").find(l)?.groupValues?.get(1)?.trim()
        }
        if (bullets.isNotEmpty()) return bullets.take(8)
        val sentences = Sentences.split(text).filter { it.length in 25..240 }
        if (sentences.size <= 2) return emptyList()
        val freq = terms.groupingBy { it }.eachCount()
        return sentences
            .map { s -> s to Tokenizer.terms(s).sumOf { freq[it] ?: 0 } / (1.0 + Tokenizer.terms(s).size / 8.0) }
            .sortedByDescending { it.second }.take(5).map { it.first }
            .sortedBy { text.indexOf(it) }
    }

    // ---------------------------------------------------------------- types

    fun classifyTypes(text: String, tasks: List<ExtractedTask>): List<KnowledgeType> {
        val lower = text.lowercase()
        val scores = mutableMapOf<KnowledgeType, Double>()
        fun bump(t: KnowledgeType, v: Double) { scores[t] = (scores[t] ?: 0.0) + v }

        val questionMarks = text.count { it == '?' }
        if (questionMarks > 0) bump(KnowledgeType.QUESTION, 1.0 + questionMarks * 0.5)
        if (Regex("""^\s*(who|what|why|how|when|where|which|is|are|can|should|does|do)\b[^.\n]*\?""", RegexOption.IGNORE_CASE).containsMatchIn(text)) bump(KnowledgeType.QUESTION, 1.5)
        if (tasks.isNotEmpty()) bump(KnowledgeType.TASK, 1.0 + tasks.size * 0.6)
        if (Regex("""\b(idea|what if|could build|we could|i could|imagine|concept for|brainstorm|app that|startup idea)\b""").containsMatchIn(lower)) bump(KnowledgeType.IDEA, 2.0)
        if (Regex("""\b(i think|i believe|in my opinion|imo|i feel that|personally|i prefer|overrated|underrated|better than|worse than|should be)\b""").containsMatchIn(lower)) bump(KnowledgeType.OPINION, 1.8)
        if (Regex("""\b(step \d|steps?:|how to|first,|then,|finally,|run the|open the|click|navigate to|go to settings)\b""").containsMatchIn(lower) ||
            Regex("""(?m)^\s*\d+[.)]\s+\p{L}""").findAll(text).count() >= 2) bump(KnowledgeType.INSTRUCTION, 2.0)
        if (text.contains("```") || Regex("""\b(function|class|api|endpoint|parameter|returns|argument|config|syntax|method)\b""").findAll(lower).count() >= 2) bump(KnowledgeType.DOCUMENTATION, 1.8)
        if (Regex("""https?://|\bdoi:|\bisbn\b|\bsource:|\bvia\b|\bcited\b|^\s*["“].+["”]\s*[-—–]""", RegexOption.MULTILINE).containsMatchIn(lower)) bump(KnowledgeType.REFERENCE, 1.5)
        if (Regex("""\b(study|studies|paper|research|benchmark|compared|comparison|results show|findings|dataset|experiment|evaluated)\b""").containsMatchIn(lower)) bump(KnowledgeType.RESEARCH, 1.7)
        if (Regex("""\b(i feel|i felt|today i|i realised|i realized|i learned|i learnt|grateful|i'm proud|lesson for me|note to self|i wonder)\b""").containsMatchIn(lower)) bump(KnowledgeType.REFLECTION, 1.8)
        if (Regex("""\b(is|are|was|were|has|have|contains|consists|measures|costs)\b""").containsMatchIn(lower) &&
            Regex("""\d""").containsMatchIn(lower)) bump(KnowledgeType.FACT, 1.0)

        val ordered = scores.entries.sortedByDescending { it.value }.map { it.key }
        return ordered.ifEmpty { listOf(if (text.length > 60) KnowledgeType.FACT else KnowledgeType.NOTE) }.take(4)
    }

    // ---------------------------------------------------------------- category

    fun chooseCategory(
        text: String,
        terms: List<String>,
        types: List<KnowledgeType>,
        tasks: List<ExtractedTask>,
        existing: List<CategoryRef>,
    ): CategoryChoice {
        val lower = text.lowercase()
        val termCounts = terms.groupingBy { it }.eachCount()
        val conceptTerms = ConceptExpander.conceptsFor(terms)

        fun profileScore(keywords: Collection<String>): Double = keywords.sumOf { k ->
            val key = DefaultTaxonomy.stemKeyword(k.lowercase())
            when {
                ' ' in key -> if (lower.contains(key)) 1.5 else 0.0
                else -> (termCounts[key] ?: 0).let { if (it > 0) 1.0 + Math.log(it.toDouble()) else 0.0 } +
                    if (key in conceptTerms) 0.5 else 0.0
            }
        }

        val scores = DefaultTaxonomy.categories
            .filter { it.name != DefaultTaxonomy.UNCATEGORIZED }
            .associate { it.name to profileScore(it.keywords) }
            .toMutableMap()

        // Structural signals.
        if (KnowledgeType.IDEA in types.take(2)) scores.merge(DefaultTaxonomy.IDEAS, 2.5, Double::plus)
        val taskHeavy = tasks.isNotEmpty() && tasks.joinToString(" ") { it.text }.length > text.length * 0.45
        if (taskHeavy) scores.merge(DefaultTaxonomy.TASKS, 3.0 + tasks.size, Double::plus)
        if (Regex("""\b(my|our|the)\s+project\b|\bproject\s*[:\-]""").containsMatchIn(lower)) scores.merge(DefaultTaxonomy.PROJECTS, 2.0, Double::plus)
        if (KnowledgeType.REFLECTION in types.take(1)) scores.merge("Personal", 1.5, Double::plus)
        if (KnowledgeType.RESEARCH in types.take(2)) scores.merge("Research", 1.0, Double::plus)
        if (KnowledgeType.REFERENCE in types.take(1) && text.length < 300) scores.merge("References", 1.0, Double::plus)

        if (UrlExtractor.linkShare(text) > 0.5) scores.merge("References", 6.0, Double::plus)

        // User-created top-level categories match on their name words.
        existing.filter { it.parent == null && DefaultTaxonomy.find(it.name) == null }.forEach { c ->
            val words = Tokenizer.terms(c.name)
            if (words.isNotEmpty()) {
                val s = words.sumOf { w -> (termCounts[w] ?: 0).toDouble() } * 2.5
                if (s > 0) scores[c.name] = s
            }
        }

        val best = scores.maxByOrNull { it.value }
        if (best == null || best.value < 1.0) return CategoryChoice(DefaultTaxonomy.UNCATEGORIZED, null, 0.2f)
        // Uncertain classifications are not guessed: weak evidence or a near tie stays Uncategorized.
        val runnerUp = scores.filter { it.key != best.key }.values.maxOrNull() ?: 0.0
        if (best.value < 2.0 || (best.value < 4.0 && runnerUp > best.value * 0.85)) {
            return CategoryChoice(DefaultTaxonomy.UNCATEGORIZED, null, 0.3f)
        }
        val total = scores.values.sum().coerceAtLeast(1.0)
        val confidence = (best.value / total).toFloat().coerceIn(0.2f, 0.95f)
        val sub = chooseSubcategory(best.key, lower, termCounts, existing)
        return CategoryChoice(best.key, sub, confidence)
    }

    private fun chooseSubcategory(category: String, lower: String, termCounts: Map<String, Int>, existing: List<CategoryRef>): String? {
        val candidates = mutableMapOf<String, Double>()
        DefaultTaxonomy.find(category)?.subcategories?.forEach { s ->
            val score = s.keywords.sumOf { k ->
                if (' ' in k) (if (lower.contains(k)) 1.5 else 0.0) else if ((termCounts[Stemmer.stem(k)] ?: 0) > 0) 1.0 else 0.0
            }
            if (score > 0) candidates[s.name] = score
        }
        existing.filter { it.parent.equals(category, ignoreCase = true) }.forEach { c ->
            val words = Tokenizer.terms(c.name)
            val score = words.sumOf { (termCounts[it] ?: 0).toDouble() } * 1.2
            if (score > 0) candidates.merge(c.name, score, Double::plus)
        }
        return candidates.maxByOrNull { it.value }?.takeIf { it.value >= 1.0 }?.key
    }

    // ---------------------------------------------------------------- tags/entities

    fun extractTags(text: String, terms: List<String> = Tokenizer.terms(text), max: Int = 8): List<String> {
        val tokens = Tokenizer.tokenize(text).filter { it.length > 2 && it !in Stopwords.words && !it.all(Char::isDigit) }
        if (tokens.isEmpty()) return emptyList()
        val counts = tokens.groupingBy { it }.eachCount()
        val known = DefaultTaxonomy.categories.flatMap { it.keywords }.toSet()
        val scored = counts.map { (tok, c) ->
            var s = c.toDouble()
            if (tok in known) s += 1.5
            if (tok.any(Char::isDigit) && tok.any(Char::isLetter)) s += 1.5 // rtx2050, gpt-4o, python3
            if (tok.length > 7) s += 0.3
            if (ConceptExpander.conceptsFor(listOf(tok)).isNotEmpty()) s += 1.0
            tok to s
        }
        val result = scored.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
            .map { it.first }
            .filter { it.length <= 30 }
            .distinctBy { Stemmer.stem(it) }
        val minScore = if (tokens.size > 40) 2.0 else 1.0
        return result.filter { t -> scored.first { it.first == t }.second >= minScore }.take(max)
    }

    fun extractEntities(text: String): List<String> {
        val found = linkedSetOf<String>()
        Regex("""\b(?:[A-Z][a-zA-Z0-9]+(?:[ \-][A-Z0-9][a-zA-Z0-9]*){0,3})\b""").findAll(text).forEach { m ->
            val v = m.value.trim()
            val first = v.split(' ').first()
            val sentenceStart = m.range.first == 0 || text.getOrNull(m.range.first - 2)?.let { it in ".!?\n" } == true
            if (v.length > 2 && (v.contains(' ') || !sentenceStart) && first.lowercase() !in Stopwords.words) found += v
        }
        Regex("""\b(?:[A-Z]{2,}[0-9]*|[A-Za-z]+-?\d+[A-Za-z0-9.]*)\b""").findAll(text).forEach { found += it.value }
        Regex("""https?://[^\s)>\]]+""").findAll(text).forEach { found += it.value.trimEnd('.', ',') }
        return found.take(15)
    }

    fun detectProject(text: String): String? {
        val m = Regex("""\bproject\s*(?:[:\-–]\s*|called\s+|named\s+)["“]?([A-Z][\w\- ]{1,40}?)["”]?(?=[.,;:\n!?]|$| is| was| will)""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""\b(?:working on|building|developing)\s+(?:my\s+|the\s+|an?\s+)?([A-Z][\w\-]+(?: [A-Z][\w\-]+){0,3})""").find(text)
        return m?.groupValues?.get(1)?.trim()?.takeIf { it.length in 2..40 }
    }

    private fun importanceOf(text: String, dates: List<ExtractedDate>): Int {
        val lower = text.lowercase()
        var score = 1
        if (Regex("""\b(important|crucial|critical|must remember|key point|essential|never forget)\b""").containsMatchIn(lower)) score++
        if (Regex("""\b(urgent|asap|immediately|emergency)\b|!!""").containsMatchIn(lower)) score++
        if (dates.any { it.isDeadline }) score++
        return score.coerceIn(0, 3)
    }

    private fun speculativeSentences(text: String): List<String> =
        Sentences.split(text).filter {
            Regex("""\b(might|may be|maybe|possibly|probably|rumou?red|i think|i believe|apparently|allegedly|unconfirmed|supposedly)\b""", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }.take(5).map { TextNormalizer.truncateAtWord(it, 160) }
}
