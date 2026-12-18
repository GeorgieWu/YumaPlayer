package re.muwmix.yuma.addons

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FetchBudgetTest {
    @Test fun boundsRetriesAndResetsForNextCall() {
        val budget = FetchBudget()
        repeat(3) { budget.charge("track") }
        assertTrue(runCatching { budget.charge("track") }.exceptionOrNull() is IOException)
        budget.reset()
        repeat(12) { budget.charge("track$it") }
        assertTrue(runCatching { budget.charge("new") }.exceptionOrNull() is IOException)
    }
}
