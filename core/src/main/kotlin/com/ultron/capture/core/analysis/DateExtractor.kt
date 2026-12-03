package com.ultron.capture.core.analysis

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Extracts explicit and relative dates from free text. Every result carries the exact
 * source phrase so nothing is invented: if a phrase is not in the text, there is no date.
 */
class DateExtractor(private val dayFirst: Boolean = true) {

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val monthPattern =
        "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val weekdays = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val numberWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "couple of" to 2, "few" to 3,
    )

    private val iso = Regex("""\b(\d{4})-(\d{1,2})-(\d{1,2})\b""")
    private val numeric = Regex("""\b(\d{1,2})[/.](\d{1,2})[/.](\d{2,4})\b""")
    private val dayMonth = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?(?:\s+of)?\s+$monthPattern\.?(?:,?\s+(\d{4}))?\b""", RegexOption.IGNORE_CASE)
    private val monthDay = Regex("""\b$monthPattern\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b(?:,?\s+(\d{4}))?""", RegexOption.IGNORE_CASE)
    private val relativeDay = Regex("""\b(day after tomorrow|today|tonight|tomorrow|tmrw|tmr)\b""", RegexOption.IGNORE_CASE)
    private val inN = Regex("""\bin\s+(\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten|couple of|few)\s+(day|week|month|year)s?\b""", RegexOption.IGNORE_CASE)
    private val nextPeriod = Regex("""\b(next|this)\s+(week|month|year|weekend)\b""", RegexOption.IGNORE_CASE)
    private val endOf = Regex("""\b(?:end of (?:the )?(week|month|year)|eow|eom)\b""", RegexOption.IGNORE_CASE)
    private val weekday = Regex("""\b(?:(next|this|on|by|coming)\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""", RegexOption.IGNORE_CASE)
    private val deadlineCue = Regex("""\b(by|before|due|deadline|until|till|no later than|submit|expires?|ends?)\b[^.\n]{0,12}$""", RegexOption.IGNORE_CASE)

    fun extract(text: String, today: LocalDate): List<ExtractedDate> {
        val found = mutableListOf<Pair<IntRange, ExtractedDate>>()
        fun overlaps(r: IntRange) = found.any { it.first.first <= r.last && r.first <= it.first.last }
        fun add(range: IntRange, date: LocalDate?) {
            if (date == null || overlaps(range)) return
            val phrase = text.substring(range.first, range.last + 1)
            val before = text.substring(maxOf(0, range.first - 30), range.first)
            val deadline = deadlineCue.containsMatchIn(before) || phrase.lowercase().startsWith("by ")
            found += range to ExtractedDate(date.toString(), phrase.trim(), deadline, contextOf(text, range))
        }

        iso.findAll(text).forEach { m ->
            add(m.range, safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()))
        }
        numeric.findAll(text).forEach { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
            val (d, mo) = when {
                a > 12 -> a to b
                b > 12 -> b to a
                dayFirst -> a to b
                else -> b to a
            }
            add(m.range, safeDate(y, mo, d))
        }
        dayMonth.findAll(text).forEach { m ->
            val month = monthIndex(m.groupValues[2]) ?: return@forEach
            add(m.range, resolveYear(m.groupValues[3].toIntOrNull(), month, m.groupValues[1].toInt(), today))
        }
        monthDay.findAll(text).forEach { m ->
            val monthWord = m.groupValues[1]
            // "may" is usually a verb; only accept it when it is directly followed by a day number.
            val month = monthIndex(monthWord) ?: return@forEach
            add(m.range, resolveYear(m.groupValues[3].toIntOrNull(), month, m.groupValues[2].toInt(), today))
        }
        relativeDay.findAll(text).forEach { m ->
            val d = when (m.groupValues[1].lowercase()) {
                "today", "tonight" -> today
                "tomorrow", "tmrw", "tmr" -> today.plusDays(1)
                "day after tomorrow" -> today.plusDays(2)
                else -> null
            }
            add(m.range, d)
        }
        inN.findAll(text).forEach { m ->
            val raw = m.groupValues[1].lowercase()
            val n = raw.toIntOrNull() ?: numberWords[raw] ?: return@forEach
            val d = when (m.groupValues[2].lowercase()) {
                "day" -> today.plusDays(n.toLong())
                "week" -> today.plusWeeks(n.toLong())
                "month" -> today.plusMonths(n.toLong())
                else -> today.plusYears(n.toLong())
            }
            add(m.range, d)
        }
        endOf.findAll(text).forEach { m ->
            val unit = m.groupValues[1].lowercase().ifEmpty { if (m.value.lowercase() == "eom") "month" else "week" }
            val d = when (unit) {
                "week" -> today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))
                "month" -> today.with(TemporalAdjusters.lastDayOfMonth())
                else -> today.with(TemporalAdjusters.lastDayOfYear())
            }
            add(m.range, d)
        }
        nextPeriod.findAll(text).forEach { m ->
            val next = m.groupValues[1].equals("next", true)
            val d = when (m.groupValues[2].lowercase()) {
                "week" -> if (next) today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)) else today
                "weekend" -> today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)).let { if (next) it.plusWeeks(1) else it }
                "month" -> if (next) today.plusMonths(1).withDayOfMonth(1) else today
                else -> if (next) LocalDate.of(today.year + 1, 1, 1) else today
            }
            // "this week/month" is too vague to be a date; only keep explicit "next ..."
            if (next || m.groupValues[2].equals("weekend", true)) add(m.range, d)
        }
        weekday.findAll(text).forEach { m ->
            val modifier = m.groupValues[1].lowercase()
            val dow = DayOfWeek.of(weekdays.indexOf(m.groupValues[2].lowercase()) + 1)
            var d = if (modifier == "this") today.with(TemporalAdjusters.nextOrSame(dow)) else today.with(TemporalAdjusters.next(dow))
            if (modifier == "next") {
                val endOfThisWeek = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                if (!d.isAfter(endOfThisWeek)) d = d.plusWeeks(1)
            }
            add(m.range, d)
        }
        return found.sortedBy { it.first.first }.map { it.second }.distinctBy { it.date to it.sourceText.lowercase() }
    }

    private fun monthIndex(word: String): Int? {
        val w = word.lowercase().take(3)
        return months.indexOf(w).takeIf { it >= 0 }?.plus(1)
    }

    private fun resolveYear(year: Int?, month: Int, day: Int, today: LocalDate): LocalDate? {
        if (year != null) return safeDate(year, month, day)
        val candidate = safeDate(today.year, month, day) ?: return null
        // Without a year, a date more than 60 days in the past most likely refers to next year.
        return if (candidate.isBefore(today.minusDays(60))) safeDate(today.year + 1, month, day) else candidate
    }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? =
        if (y !in 1900..2200 || m !in 1..12 || d !in 1..31) null else runCatching { LocalDate.of(y, m, d) }.getOrNull()

    private fun contextOf(text: String, range: IntRange): String {
        val start = text.lastIndexOfAny(charArrayOf('\n', '.', '!', '?'), range.first).let { if (it < 0) 0 else it + 1 }
        val endIdx = text.indexOfAny(charArrayOf('\n', '!', '?'), range.last).let { if (it < 0) text.length else it }
        val ctx = text.substring(start, endIdx).trim()
        return if (ctx.length > 140) ctx.take(139) + "…" else ctx
    }
}
