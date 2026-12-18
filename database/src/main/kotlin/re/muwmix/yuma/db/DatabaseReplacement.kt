package re.muwmix.yuma.db

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Only [install] touches the active database, before Room opens it. */
class DatabaseReplacement(private val live: File) {
    private val pending = live.resolveSibling(live.name + ".restore")
    private val previous = live.resolveSibling(live.name + ".previous")
    private val rollback = live.resolveSibling(live.name + ".rollback")
    private val journals = listOf("-wal", "-shm", "-journal")
    private val suffixes = journals + ""

    fun stage(validated: File) = replace(validated, pending)

    // Move the main file last. A pending file means an interrupted rotation can resume.
    // Once the candidate is in place, a previous main file is our rollback marker.
    internal fun <T : Any> install(open: () -> T): T? {
        if (rollback.exists()) return finishRollback()
        if (pending.exists()) {
            for (suffix in suffixes) {
                val from = File(live.path + suffix)
                if (from.exists()) replace(from, File(previous.path + suffix))
            }
            replace(pending, live)
        } else if (!previous.exists()) {
            return null
        }

        val result = try {
            open()
        } catch (e: Exception) {
            if (!previous.exists()) throw e
            for (suffix in journals) {
                if (!File(previous.path + suffix).exists()) Files.deleteIfExists(File(live.path + suffix).toPath())
            }
            replace(previous, rollback)
            return finishRollback()
        }
        for (suffix in suffixes) Files.deleteIfExists(File(previous.path + suffix).toPath())
        return result
    }

    // A missing previous journal here has either been restored already or never existed.
    private fun finishRollback(): Nothing? {
        for (suffix in journals) {
            val from = File(previous.path + suffix)
            if (from.exists()) replace(from, File(live.path + suffix))
        }
        replace(rollback, live)
        return null
    }

    private fun replace(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}
