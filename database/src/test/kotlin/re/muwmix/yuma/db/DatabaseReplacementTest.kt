package re.muwmix.yuma.db

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DatabaseReplacementTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun stagingDoesNotTouchLiveDatabaseAndFailedOpenRestoresWal() {
        val live = directory.newFile("song.db").apply { writeText("old") }
        val wal = directory.newFile("song.db-wal").apply { writeText("wal") }
        val restore = DatabaseReplacement(live)
        restore.stage(directory.newFile("tmp").apply { writeText("next") })
        assertEquals("old", live.readText())
        assertNull(restore.install<String> {
            assertEquals("next", live.readText())
            assertFalse(wal.exists())
            wal.writeText("incomplete")
            error("failed open")
        })
        assertEquals("old", live.readText())
        assertEquals("wal", wal.readText())
    }

    @Test fun interruptedRollbackPreservesAlreadyRestoredWal() {
        val live = directory.newFile("song.db").apply { writeText("broken") }
        directory.newFile("song.db.rollback").writeText("original")
        val wal = directory.newFile("song.db-wal").apply { writeText("old-wal") }
        directory.newFile("song.db.previous-shm").writeText("old-shm")
        assertNull(DatabaseReplacement(live).install<String> { error("reopened broken database") })
        assertEquals("original", live.readText())
        assertEquals("old-wal", wal.readText())
        assertEquals("old-shm", File(live.path + "-shm").readText())
    }

    @Test fun interruptedSwapResumesOnceAndCleansOldSidecars() {
        val live = directory.newFile("song.db").apply { writeText("old") }
        val restore = DatabaseReplacement(live)
        restore.stage(directory.newFile("new").apply { writeText("new") })
        val previousWal = directory.newFile("song.db.previous-wal")
        assertEquals("new", restore.install { live.readText() })
        assertFalse(previousWal.exists())
        assertNull(restore.install<String> { error("opened twice") })
    }
}
