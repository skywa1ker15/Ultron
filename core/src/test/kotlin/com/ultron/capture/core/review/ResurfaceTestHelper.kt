package com.ultron.capture.core.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.time.LocalDate

object ResurfaceTestHelper {
    fun assertStable() {
        val day = 86_400_000L
        val now = 100 * day
        val c = (1L..30L).map { ReviewCandidate(it, now - it * day, null, (it % 3).toInt(), it % 5 == 0L, 0) }
        val today = LocalDate.of(2026, 12, 3)
        val a = Resurfacer.pick(c, today, now)
        assertEquals(a, Resurfacer.pick(c, today, now))
        assertEquals(3, a.size)
        assertFalse(a.contains(1L) || a.contains(2L)) // too new (< 3 days)
        assertTrue(Resurfacer.pick(emptyList(), today, now).isEmpty())
    }
}
