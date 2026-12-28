package dev.soundwave.app.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WinterBreakTest {
    @Test fun startsOnDecember20Inclusive() {
        assertFalse(isWinterBreak(LocalDate.of(2026, 12, 19)))
        assertTrue(isWinterBreak(LocalDate.of(2026, 12, 20)))
        assertTrue(isWinterBreak(LocalDate.of(2026, 12, 28)))
    }

    @Test fun continuesThroughJanuary14Inclusive() {
        assertTrue(isWinterBreak(LocalDate.of(2027, 1, 1)))
        assertTrue(isWinterBreak(LocalDate.of(2027, 1, 14)))
        assertFalse(isWinterBreak(LocalDate.of(2027, 1, 15)))
    }

    @Test fun repeatsEveryYearButNotInSummer() {
        for (year in listOf(2023, 2024, 2031)) {
            assertTrue(isWinterBreak(LocalDate.of(year, 1, 14)))
            assertFalse(isWinterBreak(LocalDate.of(year, 7, 1)))
            assertTrue(isWinterBreak(LocalDate.of(year, 12, 20)))
        }
    }
}
