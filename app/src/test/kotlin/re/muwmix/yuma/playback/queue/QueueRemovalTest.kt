package re.muwmix.yuma.playback.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueRemovalTest {
    @Test fun usesSurvivingOccurrencesInEachOrder() {
        assertEquals(2, restorePosition(listOf(1, 2, 3), 2, listOf(1, 4, 3)))
        assertEquals(1, restorePosition(listOf(3, 2, 1), 2, listOf(3, 1, 4)))
        assertEquals(1, restorePosition(listOf(1, 2, 3), 2, listOf(1)))
        assertNull(restorePosition(listOf(1, 2, 3), 2, listOf(4)))
        assertNull(restorePosition(listOf(1, 2, 3), 2, listOf(1, 2, 3)))
    }
}
