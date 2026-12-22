/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.playback.queue

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import re.muwmix.yuma.models.PersistPlayerState
import re.muwmix.yuma.models.PersistQueue
import re.muwmix.yuma.playback.queues.ListQueue

@OptIn(ExperimentalCoroutinesApi::class)
class QueuePersistenceStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun teardown() = Dispatchers.resetMain()

    private fun snapshot(id: String, position: Long): QueueSaveSnapshot {
        val items = listOf(MediaItem.Builder().setMediaId(id).build())
        return QueueSaveSnapshot(
            ListQueue(items = items), "Queue", items, 0, position, false,
            Player.REPEAT_MODE_OFF, false, 1f, Player.STATE_READY,
        )
    }

    @Test
    fun capturedSaveCannotRestoreClearedQueueOrOverwriteItsReplacement() = runTest(dispatcher) {
        var current = snapshot("first", 750L)
        val delegate = mockk<QueuePersistenceStore.Delegate>()
        every { delegate.isRestoringPersistentState() } returns false
        every { delegate.getSaveSnapshot() } answers { current }
        val store = QueuePersistenceStore(temp.root, mockk(), this, dispatcher, delegate = delegate)
        val pendingSave = checkNotNull(store.captureSaveAction())

        store.clearPersistedQueueFiles()
        current = snapshot("second", 0L)
        store.saveQueueToDisk(immediate = true)
        pendingSave()

        val queue = store.readPersistentObject<PersistQueue>(QueuePersistenceStore.PERSISTENT_QUEUE_FILE)
        val state = store.readPersistentObject<PersistPlayerState>(QueuePersistenceStore.PERSISTENT_PLAYER_STATE_FILE)
        assertEquals("second", queue?.items?.single()?.id)
        assertEquals(0L, state?.currentPosition)
    }

    @Test
    fun failedSaveRetriesAndQueueReplacementResetsPositionEvenWithinOneSecond() = runTest(dispatcher) {
        var current = snapshot("first", 750L)
        val delegate = mockk<QueuePersistenceStore.Delegate>()
        every { delegate.isRestoringPersistentState() } returns false
        every { delegate.getSaveSnapshot() } answers { current }
        val dir = temp.root.resolve("missing")
        val store = QueuePersistenceStore(dir, mockk(), this, dispatcher, delegate = delegate)
        fun queue() = store.readPersistentObject<PersistQueue>(QueuePersistenceStore.PERSISTENT_QUEUE_FILE)
        fun state() = store.readPersistentObject<PersistPlayerState>(QueuePersistenceStore.PERSISTENT_PLAYER_STATE_FILE)

        store.saveQueueToDisk(immediate = true)
        assertNull(queue())
        assertTrue(dir.mkdir())
        store.saveQueueToDisk(immediate = true)
        assertEquals("first", queue()?.items?.single()?.id)
        assertEquals(750L, state()?.currentPosition)

        current = snapshot("second", 0L)
        store.saveQueueToDisk(immediate = true)
        assertEquals("second", queue()?.items?.single()?.id)
        assertEquals(0L, state()?.currentPosition)

        current = snapshot("second", 1500L)
        store.saveQueueToDisk(immediate = true)
        assertEquals(0L, queue()?.position)
        assertEquals(1500L, state()?.currentPosition)

        store.clearPersistedQueueFiles()
        assertNull(queue())
        assertNull(state())
        store.saveQueueToDisk(immediate = true)
        assertEquals(1500L, queue()?.position)
    }
}
