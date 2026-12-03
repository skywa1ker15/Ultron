package com.ultron.capture.core.text

/** Finds web links in free text. Only http(s) links are ever returned. */
object UrlExtractor {
    private val url = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'`)\]}]+""")
    private val trailing = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')

    fun extract(text: String, max: Int = 50): List<String> =
        url.findAll(text).map { it.value.trimEnd(*trailing) }
            .map { if (it.startsWith("www.", true)) "https://$it" else it }
            .filter(::isSafe).distinct().take(max).toList()

    fun isSafe(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)

    fun host(u: String): String? =
        Regex("""(?i)^https?://([^/:?#]+)""").find(u)?.groupValues?.get(1)?.removePrefix("www.")?.lowercase()

    /** Fraction (0..1) of the non-blank characters that belong to links. */
    fun linkShare(text: String): Double {
        val total = text.count { !it.isWhitespace() }
        if (total == 0) return 0.0
        val inLinks = url.findAll(text).sumOf { m -> m.value.count { !it.isWhitespace() } }
        return inLinks.toDouble() / total
    }
}

/**
 * Turns raw pasted text into clean Markdown without changing, dropping or inventing any
 * wording: it only normalises whitespace, bullets, numbering, headings and code blocks.
 */
object ContentStructurer {
    private val bullet = Regex("""^(\s*)(?:[•●▪◦‣▫·]|[-–—*+])\s+(.*)$""")
    private val numbered = Regex("""^(\s*)(\d{1,3})[.)]\s+(.*)$""")
    private val checkbox = Regex("""^(\s*)[☐☑✔✓]\s*(.*)$""")
    private val mdHeading = Regex("""^#{1,6}\s+\S.*$""")
    private val keyValue = Regex("""^([A-Za-z][A-Za-z0-9 _/\-]{1,28}):\s+(\S.*)$""")
    private val fence = Regex("""^\s*(```|~~~)""")
    private val codeLike = Regex("""[;{}]\s*$|^\s*(def|fun|class|import|from|#include|public|private|const|let|var|function|return|SELECT|INSERT|UPDATE)\b|=>|->|::""")

    fun structure(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trimEnd() }
        val out = ArrayList<String>(lines.size + 16)
        fun blankBefore() { if (out.isNotEmpty() && out.last().isNotEmpty()) out += "" }
        fun lastIsList() = out.lastOrNull()?.let { it.startsWith("- ") || it.matches(Regex("""^\s*\d+\.\s.*""")) || it.startsWith("  ") } == true

        var i = 0
        var inFence = false
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (fence.containsMatchIn(line)) { inFence = !inFence; if (inFence) blankBefore(); out += line.trim(); if (!inFence) out += ""; i++; continue }
            if (inFence) { out += line; i++; continue }

            if (trimmed.isEmpty()) { if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""; i++; continue }

            // Indented or code-looking runs become fenced blocks.
            val run = codeRun(lines, i)
            if (run > 0) {
                blankBefore(); out += "```"
                for (k in i until i + run) out += lines[k].removePrefix("    ").removePrefix("\t")
                out += "```"; out += ""
                i += run; continue
            }

            // Setext headings ("Title" over === / ---).
            val next = lines.getOrNull(i + 1)?.trim()
            if (next != null && next.length >= 3 && Regex("""^=+$""").matches(next) && trimmed.length <= 100) {
                blankBefore(); out += "# $trimmed"; out += ""; i += 2; continue
            }
            if (next != null && next.length >= 3 && Regex("""^-+$""").matches(next) && trimmed.length <= 100 && !trimmed.startsWith("-") && out.lastOrNull().orEmpty().isEmpty()) {
                blankBefore(); out += "## $trimmed"; out += ""; i += 2; continue
            }
            if (mdHeading.matches(trimmed)) { blankBefore(); out += trimmed; out += ""; i++; continue }

            // Lists.
            val nm = numbered.matchEntire(line)
            if (nm != null) {
                if (!lastIsList()) blankBefore()
                out += "${indentOf(nm.groupValues[1])}${nm.groupValues[2]}. ${nm.groupValues[3]}"; i++; continue
            }
            val cb = checkbox.matchEntire(line)
            if (cb != null) {
                if (!lastIsList()) blankBefore()
                out += "${indentOf(cb.groupValues[1])}- [${if (line.trim().startsWith("☐")) " " else "x"}] ${cb.groupValues[2]}"; i++; continue
            }
            val b = bullet.matchEntire(line)
            if (b != null && !isRule(trimmed)) {
                if (!lastIsList()) blankBefore()
                out += "${indentOf(b.groupValues[1])}- ${b.groupValues[2]}"; i++; continue
            }

            // Key: value groups of three or more lines become a bullet list.
            val kv = keyValueRun(lines, i)
            if (kv >= 3) {
                blankBefore()
                for (k in i until i + kv) {
                    val m = keyValue.matchEntire(lines[k].trim())!!
                    out += "- **${m.groupValues[1]}:** ${m.groupValues[2]}"
                }
                out += ""; i += kv; continue
            }

            // Short title lines: "Heading:" before a list, or ALL CAPS lines.
            val following = lines.getOrNull(i + 1).orEmpty()
            val followedByList = bullet.matches(following) || numbered.matches(following) || checkbox.matches(following)
            if (trimmed.endsWith(":") && trimmed.length in 3..80 && followedByList && !trimmed.contains(". ")) {
                blankBefore(); out += "### ${trimmed.removeSuffix(":")}"; out += ""; i++; continue
            }
            val letters = trimmed.filter { it.isLetter() }
            if (letters.length >= 4 && letters.all { it.isUpperCase() } && trimmed.length <= 70 && !trimmed.endsWith(".") && !trimmed.contains("://")) {
                blankBefore(); out += "## ${TextNormalizer.titleCase(trimmed.lowercase())}"; out += ""; i++; continue
            }

            // Plain paragraph line.
            if (lastIsList() && out.last().isNotEmpty()) out += ""
            out += trimmed
            i++
        }
        return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun indentOf(ws: String): String = " ".repeat(((ws.replace("\t", "    ").length) / 2 * 2).coerceAtMost(8))

    private fun isRule(t: String) = Regex("""^(?:-{3,}|\*{3,}|_{3,}|={3,})$""").matches(t)

    /** Number of consecutive lines starting at [from] that form an indented or code-like block, or 0. */
    private fun codeRun(lines: List<String>, from: Int): Int {
        fun indented(s: String) = s.isNotBlank() && (s.startsWith("    ") || s.startsWith("\t")) && !bullet.matches(s) && !numbered.matches(s)
        var n = 0
        while (from + n < lines.size && (indented(lines[from + n]) || (n > 0 && lines[from + n].isBlank() && indented(lines.getOrElse(from + n + 1) { "" })))) n++
        while (n > 0 && lines[from + n - 1].isBlank()) n--
        if (n >= 2) return n
        // Unindented but clearly code: 3+ consecutive code-looking lines.
        var m = 0
        while (from + m < lines.size && lines[from + m].isNotBlank() && codeLike.containsMatchIn(lines[from + m])) m++
        return if (m >= 3) m else 0
    }

    private fun keyValueRun(lines: List<String>, from: Int): Int {
        var n = 0
        while (from + n < lines.size && keyValue.matches(lines[from + n].trim()) && !lines[from + n].contains("://")) n++
        return n
    }
}

/**
 * Checks that an organised rewrite (for example one produced by an AI model) still contains
 * every number, link, e-mail address and inline-code token of the original, and is not a
 * lossy summary. Used to decide whether an AI rewrite may replace the on-device structure.
 */
object Coverage {
    private val protectedTokens = Regex("""https?://[^\s<>"')\]]+|www\.[^\s<>"')\]]+|[\w.+-]+@[\w-]+\.[\w.]+|\d[\d.,:/\-]*\d|\d|`[^`\n]{1,80}`""")

    fun tokens(text: String): Set<String> =
        protectedTokens.findAll(text).map { norm(it.value) }.filter { it.isNotEmpty() }.toSet()

    private fun norm(s: String) = s.trim().trimEnd('.', ',', ';', ':', ')', ']').trimStart('(').lowercase()
        .removeSurrounding("`").removePrefix("https://").removePrefix("http://").trimEnd('/')

    fun missing(original: String, organized: String): List<String> {
        val have = tokens(organized)
        val haveText = organized.lowercase()
        return tokens(original).filter { it !in have && !haveText.contains(it) }
    }

    fun isFaithful(original: String, organized: String, minLengthRatio: Double = 0.3): Boolean {
        if (organized.isBlank()) return false
        if (original.length > 600 && organized.length < original.length * minLengthRatio) return false
        return missing(original, organized).isEmpty()
    }
}
