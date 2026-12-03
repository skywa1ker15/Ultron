package com.ultron.capture.core.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Minimal projection of an entry used for statistics, so nothing here needs the full text. */
data class InsightEntry(
    val id: Long,
    val title: String,
    val category: String,
    val tags: List<String>,
    val createdAt: Long,
    val isTask: Boolean = false,
    val isIdea: Boolean = false,
    val isProject: Boolean = false,
)

data class DayCount(val day: LocalDate, val count: Int)
data class TagPair(val a: String, val b: String, val weight: Int)
data class CategoryRelation(val a: String, val b: String, val shared: Int)

/** Every figure is derived from the stored entries; there are no placeholder values. */
object Insights {
    fun categoryCounts(es: List<InsightEntry>): List<Pair<String, Int>> =
        es.groupingBy { it.category }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }

    fun tagCounts(es: List<InsightEntry>, limit: Int = 30): List<Pair<String, Int>> =
        es.flatMap { it.tags.distinct() }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(limit).map { it.key to it.value }

    /** Entries captured per day over the last [days] days, oldest first, with zero days included. */
    fun daily(es: List<InsightEntry>, today: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): List<DayCount> {
        val by = es.groupingBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }.eachCount()
        return (days - 1 downTo 0).map { today.minusDays(it.toLong()).let { d -> DayCount(d, by[d] ?: 0) } }
    }

    /** Running total of entries at the end of each of the last [days] days. */
    fun cumulative(es: List<InsightEntry>, today: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): List<DayCount> {
        val start = today.minusDays((days - 1).toLong())
        var run = es.count { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate().isBefore(start) }
        return daily(es, today, days, zone).map { run += it.count; DayCount(it.day, run) }
    }

    /** Number of entries added within the last [days] days (including today). */
    fun addedWithin(es: List<InsightEntry>, today: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): Int {
        val from = today.minusDays((days - 1).toLong())
        return es.count { !Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate().isBefore(from) }
    }

    /** Percentage growth of the last [days] days against the [days] before them; null when there is no earlier data. */
    fun growthPercent(es: List<InsightEntry>, today: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): Int? {
        val recent = addedWithin(es, today, days, zone)
        val prior = addedWithin(es.filter { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate().isBefore(today.minusDays((days - 1).toLong())) }, today.minusDays(days.toLong()), days, zone)
        return if (prior == 0) null else ((recent - prior) * 100.0 / prior).toInt()
    }

    /** Tags that appear together on the same entry. */
    fun tagPairs(es: List<InsightEntry>, minWeight: Int = 1, limit: Int = 40): List<TagPair> {
        val m = HashMap<Pair<String, String>, Int>()
        es.forEach { e ->
            val t = e.tags.distinct().sorted().take(12)
            for (i in t.indices) for (j in i + 1 until t.size) m.merge(t[i] to t[j], 1, Int::plus)
        }
        return m.entries.filter { it.value >= minWeight }
            .sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }.thenBy { it.key.first }.thenBy { it.key.second })
            .take(limit).map { TagPair(it.key.first, it.key.second, it.value) }
    }

    /** Categories related through shared tags: a category pair scores by how many tags both use. */
    fun categoryRelations(es: List<InsightEntry>, limit: Int = 30): List<CategoryRelation> {
        val tagCats = HashMap<String, MutableSet<String>>()
        es.forEach { e -> e.tags.forEach { t -> tagCats.getOrPut(t) { sortedSetOf() }.add(e.category) } }
        val m = HashMap<Pair<String, String>, Int>()
        tagCats.values.forEach { cs ->
            val l = cs.sorted()
            for (i in l.indices) for (j in i + 1 until l.size) m.merge(l[i] to l[j], 1, Int::plus)
        }
        return m.entries.sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }.thenBy { it.key.first }.thenBy { it.key.second })
            .take(limit).map { CategoryRelation(it.key.first, it.key.second, it.value) }
    }

    /** Entries grouped by calendar month, newest month first, newest entry first inside each month. */
    fun timeline(es: List<InsightEntry>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, List<InsightEntry>>> =
        es.sortedByDescending { it.createdAt }
            .groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate().let { d -> "%04d-%02d".format(d.year, d.monthValue) } }
            .toList().sortedByDescending { it.first }
}
