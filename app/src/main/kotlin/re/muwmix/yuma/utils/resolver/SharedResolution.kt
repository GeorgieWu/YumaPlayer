/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.utils.resolver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Share only overlapping requests. A cancelled prefetch cannot cancel another caller's playback. */
internal class SharedResolution<K : Any, V> {
    private class Entry<V>(val work: Deferred<V>, var users: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = mutableMapOf<K, Entry<V>>()

    suspend fun resolve(key: K, fetch: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        val entry = synchronized(entries) {
            val active = entries[key]?.takeUnless { it.work.isCompleted }
                ?: Entry(scope.async(start = CoroutineStart.LAZY) { fetch() }).also { entries[key] = it }
            active.users++
            active
        }
        try {
            return entry.work.await()
        } finally {
            val last = synchronized(entries) {
                entry.users--
                if (entry.users == 0 && entries[key] === entry) entries.remove(key)
                entry.users == 0
            }
            if (last) entry.work.cancel()
        }
    }
}
