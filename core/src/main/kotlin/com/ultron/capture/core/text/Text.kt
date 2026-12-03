package com.ultron.capture.core.text

/** Lightweight, dependency-free text processing used by the offline engine. */
object Tokenizer {
    // Keeps technical tokens intact: c++, c#, gpt-4o, node.js, rtx2050, 3.5
    private val tokenRegex = Regex("""[\p{L}\p{N}][\p{L}\p{N}+#._\-]*""")

    fun tokenize(text: String): List<String> =
        tokenRegex.findAll(text.lowercase())
            .map { it.value.trimEnd('.', '-', '_') }
            .filter { it.isNotEmpty() }
            .toList()

    /** Tokens with stopwords removed and light stemming applied. */
    fun terms(text: String): List<String> =
        tokenize(text).filter { it.length > 1 && it !in Stopwords.words }.map { Stemmer.stem(it) }
}

object Stopwords {
    val words: Set<String> = """
        a about above after again against all also am an and any are aren't as at be because been before being
        below between both but by can can't cannot could couldn't did didn't do does doesn't doing don't down during
        each etc few for from further get got had hadn't has hasn't have haven't having he he'd he'll he's her here
        here's hers herself him himself his how how's i i'd i'll i'm i've if in into is isn't it it's its itself just
        let's like me more most mustn't my myself no nor not now of off on once only or other ought our ours ourselves
        out over own really same shan't she she'd she'll she's should shouldn't so some such than that that's the
        their theirs them themselves then there there's these they they'd they'll they're they've this those through
        to too under until up us very was wasn't we we'd we'll we're we've were weren't what what's when when's where
        where's which while who who's whom why why's will with won't would wouldn't yes yet you you'd you'll you're
        you've your yours yourself yourselves thing things one two also via per much many may might must shall
        im ive dont doesnt didnt cant wont isnt thats theres lets ok okay yeah maybe something anything everything
        today tomorrow yesterday want wanted need needs use used using make made know think going go see well even
        still way lot lots new good better best another every around
    """.trimIndent().split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
}

/** Very small suffix-stripping stemmer; deterministic and good enough for matching. */
object Stemmer {
    fun stem(word: String): String {
        if (word.length <= 3 || word.any { it.isDigit() } || word.any { it in "+#." }) return word
        var w = word
        when {
            w.endsWith("ies") && w.length > 4 -> w = w.dropLast(3) + "y"
            w.endsWith("sses") -> w = w.dropLast(2)
            w.endsWith("ss") || w.endsWith("us") || w.endsWith("is") -> {}
            w.endsWith("s") && w.length > 3 -> w = w.dropLast(1)
        }
        when {
            w.endsWith("ing") && w.length > 5 -> w = undouble(w.dropLast(3))
            w.endsWith("ed") && w.length > 4 -> w = undouble(w.dropLast(2))
        }
        when {
            w.endsWith("ization") -> w = w.dropLast(7) + "ize"
            w.endsWith("isation") -> w = w.dropLast(7) + "ize"
            w.endsWith("ational") -> w = w.dropLast(7) + "ate"
            w.endsWith("fulness") -> w = w.dropLast(4)
            w.endsWith("ness") && w.length > 6 -> w = w.dropLast(4)
            w.endsWith("ly") && w.length > 5 -> w = w.dropLast(2)
        }
        if (w.endsWith("ise") && w.length > 5) w = w.dropLast(3) + "ize"
        return w
    }

    private fun undouble(w: String): String =
        if (w.length > 3 && w[w.length - 1] == w[w.length - 2] && w.last() !in "lsz") w.dropLast(1) else w
}

object Sentences {
    private val splitter = Regex("""(?<=[.!?])\s+(?=[\p{Lu}\p{N}"'(\[])|\n{1,}""")

    fun split(text: String): List<String> =
        text.split(splitter).map { it.trim().trimStart('-', '*', '•', ' ').trim() }.filter { it.length > 1 }
}

object TextNormalizer {
    private val ws = Regex("\\s+")
    fun normalizeForHash(text: String): String = ws.replace(text.lowercase().trim(), " ")

    fun fnv1a64(text: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (b in text.encodeToByteArray()) {
            hash = hash xor (b.toLong() and 0xff)
            hash *= 0x100000001b3L
        }
        return hash
    }

    fun contentHash(text: String): String = java.lang.Long.toHexString(fnv1a64(normalizeForHash(text)))

    fun truncateAtWord(text: String, max: Int): String {
        val t = ws.replace(text.trim(), " ")
        if (t.length <= max) return t
        val cut = t.lastIndexOf(' ', max - 1).takeIf { it > max / 2 } ?: (max - 1)
        return t.substring(0, cut).trimEnd(',', ';', ':', '-', ' ') + "…"
    }

    fun titleCase(s: String): String = s.split(' ').joinToString(" ") { w ->
        if (w.length <= 3 && w.lowercase() in setOf("and", "or", "of", "the", "a", "an", "in", "on", "to", "for", "vs"))
            w.lowercase()
        else if (w.any { it.isUpperCase() } || w.any { it.isDigit() }) w
        else w.replaceFirstChar { it.uppercaseChar() }
    }.replaceFirstChar { it.uppercaseChar() }
}
