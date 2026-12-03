package com.ultron.capture.core.review

import java.time.LocalDate
import kotlin.random.Random

data class ReviewCandidate(
    val id: Long,
    val createdAt: Long,
    val lastViewedAt: Long?,
    val importance: Int,
    val favorite: Boolean,
    val viewCount: Int,
)

/** Picks old notes to resurface. Stable for a given day so the daily review doesn't reshuffle. */
object Resurfacer {
    private const val DAY = 86_400_000L

    fun pick(candidates: List<ReviewCandidate>, today: LocalDate, nowMillis: Long, count: Int = 3, minAgeDays: Int = 3): List<Long> {
        val eligible = candidates.filter { nowMillis - it.createdAt >= minAgeDays * DAY }
        if (eligible.isEmpty()) return emptyList()
        val rnd = Random(today.toEpochDay())
        val weighted = eligible.map { c ->
            val sinceSeen = (nowMillis - (c.lastViewedAt ?: c.createdAt)).coerceAtLeast(0) / DAY.toDouble()
            val w = (1.0 + c.importance) * (if (c.favorite) 1.5 else 1.0) * (1.0 + kotlin.math.ln(1.0 + sinceSeen)) / (1.0 + c.viewCount * 0.2)
            c.id to w * (0.5 + rnd.nextDouble())
        }
        return weighted.sortedByDescending { it.second }.take(count).map { it.first }
    }
}
