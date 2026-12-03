package com.ultron.capture.core.analysis

import java.time.LocalDate

/** Extracts actionable tasks that are explicitly stated in the text. */
class TaskExtractor(private val dates: DateExtractor = DateExtractor()) {

    private val imperativeVerbs = setOf(
        "buy", "call", "email", "text", "message", "fix", "finish", "write", "send", "book", "schedule", "review",
        "update", "install", "research", "check", "order", "pay", "submit", "prepare", "contact", "ask", "read",
        "watch", "learn", "test", "deploy", "clean", "organise", "organize", "plan", "create", "build", "set",
        "setup", "renew", "cancel", "return", "pick", "collect", "post", "upload", "download", "backup", "back",
        "configure", "follow", "reply", "draft", "register", "apply", "complete", "refactor", "investigate",
        "compare", "try", "sign", "file", "print", "visit", "meet", "arrange", "confirm", "migrate", "add", "remove",
    )

    private val checkbox = Regex("""^\s*(?:[-*+•]|\d+[.)])?\s*\[\s?]\s*(.+)$""")
    private val doneCheckbox = Regex("""^\s*(?:[-*+•]|\d+[.)])?\s*\[[xX✓]]""")
    private val labelled = Regex("""^\s*(?:[-*+•]\s*)?(?:todo|to-do|to do|task|action item|action|next step)\s*[:\-–]\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val phrased = Regex(
        """\b(?:i|we)\s+(?:really\s+)?(?:need|have|has|got|must|should)\s+to\s+([^.!?\n;]+)|\b(?:i|we)\s+must\s+([^.!?\n;]+)|\b(?:remember|don'?t forget|do not forget|remind me)\s+to\s+([^.!?\n;]+)|\bneed\s+to\s+([^.!?\n;]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val bullet = Regex("""^\s*(?:[-*+•]|\d+[.)])\s+(.+)$""")

    fun extract(text: String, today: LocalDate): List<ExtractedTask> {
        val result = linkedMapOf<String, ExtractedTask>()
        val lines = text.lines()
        val multiLine = lines.count { it.isNotBlank() } > 1

        fun add(raw: String, line: String) {
            val cleaned = clean(raw) ?: return
            val due = dates.extract(line, today).firstOrNull()?.date
            result.putIfAbsent(cleaned.lowercase(), ExtractedTask(cleaned, due))
        }

        for (line in lines) {
            if (line.isBlank() || doneCheckbox.containsMatchIn(line)) continue
            val box = checkbox.find(line)
            if (box != null) { add(box.groupValues[1], line); continue }
            val label = labelled.find(line)
            if (label != null) { add(label.groupValues[1], line); continue }
            var matched = false
            phrased.findAll(line).forEach { m ->
                val g = m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return@forEach
                add(g, line); matched = true
            }
            if (matched) continue
            val body = bullet.find(line)?.groupValues?.get(1) ?: if (multiLine) line.trim() else null
            if (body != null && body.length <= 140) {
                val first = body.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.trim(':', ',') ?: continue
                if (first in imperativeVerbs) add(body, line)
            }
        }
        return result.values.take(25)
    }

    private fun clean(raw: String): String? {
        var t = raw.trim().trimEnd('.', ',', ';', ':', '!').trim()
        t = t.removePrefix("to ").trim()
        if (t.length < 3 || t.split(' ').size > 30) return null
        if (t.length > 160) t = t.take(159) + "…"
        return t.replaceFirstChar { it.uppercaseChar() }
    }
}
