package cumulo.ui.pages

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanHeatmapTest {
    @Test
    fun `annual rate weights tasks rather than averaging daily percentages`() {
        val done = mapOf("2026-01-01" to 1, "2026-01-02" to 1)
        val planned = mapOf("2026-01-01" to 1, "2026-01-02" to 9)

        assertEquals(20, annualCompletionPercent(done, planned, LocalDate.of(2026, 1, 2)))
    }

    @Test
    fun `annual rate excludes future and previous year records and clamps invalid counts`() {
        val done = mapOf(
            "2025-12-31" to 10,
            "2026-01-01" to 5,
            "2026-01-02" to -1,
            "2026-01-03" to 10,
        )
        val planned = mapOf(
            "2025-12-31" to 10,
            "2026-01-01" to 2,
            "2026-01-02" to 2,
            "2026-01-03" to 10,
        )

        assertEquals(50, annualCompletionPercent(done, planned, LocalDate.of(2026, 1, 2)))
    }

    @Test
    fun `annual rate is absent when no task is planned`() {
        assertNull(
            annualCompletionPercent(emptyMap(), emptyMap(), LocalDate.of(2026, 1, 1)),
        )
    }

    @Test
    fun `heatmap allocates two fixed columns to every month`() {
        assertEquals(24, HEATMAP_COLUMNS)
        assertEquals(16, HEATMAP_ROWS)
        assertEquals(LocalDate.of(2026, 1, 1), heatmapDateAt(2026, 0, 0))
        assertEquals(LocalDate.of(2026, 1, 16), heatmapDateAt(2026, 0, 15))
        assertEquals(LocalDate.of(2026, 1, 17), heatmapDateAt(2026, 1, 0))
        assertEquals(LocalDate.of(2026, 12, 31), heatmapDateAt(2026, 23, 14))
        assertNull(heatmapDateAt(2026, 23, 15))
    }

    @Test
    fun `heatmap leaves nonexistent month dates blank including leap day slots`() {
        assertNull(heatmapDateAt(2026, 3, 12))
        assertNull(heatmapDateAt(2026, 3, 15))
        assertEquals(LocalDate.of(2028, 2, 29), heatmapDateAt(2028, 3, 12))
        assertNull(heatmapDateAt(2028, 3, 15))
    }
}
