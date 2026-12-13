package cumulo.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionStateTest {
    @Test
    fun `pending or failed operation retains selection and completed removals prune missing ids`() {
        val selected = setOf("a", "b")
        assertEquals(selected, retainedSelection(setOf("a", "b", "c"), selected))
        assertEquals(setOf("b"), retainedSelection(setOf("b", "c"), selected))
        assertEquals(emptySet<String>(), retainedSelection(emptySet(), selected))
    }

    @Test
    fun `inverting after refresh cannot resurrect stale ids`() {
        val present = setOf("a", "b", "c")
        val selected = setOf("a", "removed")
        val inverted = invertedSelection(present, selected)
        assertEquals(setOf("b", "c"), inverted)
        assertEquals(retainedSelection(present, selected), invertedSelection(present, inverted))
    }

    @Test
    fun `inversion handles all selected none selected and empty universe`() {
        val present = setOf("a", "b")
        assertEquals(present, invertedSelection(present, emptySet()))
        assertEquals(emptySet<String>(), invertedSelection(present, present))
        assertEquals(emptySet<String>(), invertedSelection(emptySet(), setOf("removed")))
    }
}
