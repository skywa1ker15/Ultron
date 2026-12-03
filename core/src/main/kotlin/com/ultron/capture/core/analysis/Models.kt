package com.ultron.capture.core.analysis

import kotlinx.serialization.Serializable

/** The nature of a piece of knowledge. Used to distinguish facts from opinions, ideas, etc. */
@Serializable
enum class KnowledgeType(val label: String) {
    FACT("Fact"),
    OPINION("Opinion"),
    IDEA("Idea"),
    QUESTION("Question"),
    INSTRUCTION("Instruction"),
    TASK("Task"),
    RESEARCH("Research"),
    REFERENCE("Reference"),
    REFLECTION("Personal reflection"),
    DOCUMENTATION("Technical documentation"),
    NOTE("Note");

    companion object {
        fun parse(value: String?): KnowledgeType? {
            if (value.isNullOrBlank()) return null
            val v = value.trim().uppercase().replace(' ', '_').replace('-', '_')
            return entries.firstOrNull { it.name == v }
                ?: when (v) {
                    "PERSONAL_REFLECTION", "JOURNAL" -> REFLECTION
                    "TECHNICAL_DOCUMENTATION", "DOCS", "CODE" -> DOCUMENTATION
                    "TODO", "ACTION" -> TASK
                    "HOW_TO", "TUTORIAL", "GUIDE" -> INSTRUCTION
                    "LINK", "QUOTE", "CITATION" -> REFERENCE
                    else -> null
                }
        }
    }
}

@Serializable
enum class AnalysisSource { LOCAL, AI, MANUAL }

@Serializable
data class ExtractedTask(
    val text: String,
    /** ISO-8601 date (yyyy-MM-dd) when a due date was stated in the source text. */
    val dueDate: String? = null,
)

@Serializable
data class ExtractedDate(
    /** ISO-8601 date (yyyy-MM-dd). */
    val date: String,
    /** The exact phrase in the source that produced this date. */
    val sourceText: String,
    val isDeadline: Boolean = false,
    val context: String = "",
)

@Serializable
data class SuggestedRelation(val entryId: Long, val reason: String)

@Serializable
data class Analysis(
    val title: String,
    val summary: String,
    val category: String,
    val subcategory: String? = null,
    val tags: List<String> = emptyList(),
    val primaryType: KnowledgeType = KnowledgeType.NOTE,
    val types: List<KnowledgeType> = emptyList(),
    val keyPoints: List<String> = emptyList(),
    val tasks: List<ExtractedTask> = emptyList(),
    val dates: List<ExtractedDate> = emptyList(),
    val entities: List<String> = emptyList(),
    /** 0 = low, 1 = normal, 2 = high, 3 = critical */
    val importance: Int = 1,
    val projectName: String? = null,
    val relations: List<SuggestedRelation> = emptyList(),
    /** Statements the analyser flagged as speculation/opinion rather than established fact. */
    val caveats: List<String> = emptyList(),
    /** Clean Markdown version of the capture (no wording invented or removed). */
    val organizedContent: String = "",
    /** http(s) links found in the capture. */
    val urls: List<String> = emptyList(),
    val confidence: Float = 0.5f,
    val source: AnalysisSource = AnalysisSource.LOCAL,
    val provider: String? = null,
    val model: String? = null,
)
