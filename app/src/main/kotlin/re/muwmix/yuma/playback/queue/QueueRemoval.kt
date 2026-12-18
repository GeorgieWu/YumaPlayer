package re.muwmix.yuma.playback.queue

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import re.muwmix.yuma.playback.PlayerConnection

/** Anchors are window occurrences, so repeated songs remain distinct. */
internal fun restorePosition(before: List<Any>, removed: Any, now: List<Any>): Int? {
    val index = before.indexOf(removed)
    if (index < 0 || removed in now) return null
    if (before.size == 1 && now.isEmpty()) return 0
    val positions = now.withIndex().associate { it.value to it.index }
    for (i in index + 1 until before.size) positions[before[i]]?.let { return it }
    for (i in index - 1 downTo 0) positions[before[i]]?.let { return it + 1 }
    return null // The queue was replaced.
}

private fun Timeline.uids(shuffled: Boolean): List<Any> {
    val window = Timeline.Window()
    var index = getFirstWindowIndex(shuffled)
    return List(windowCount) {
        getWindow(index, window).uid.also {
            index = getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffled)
        }
    }
}

internal class QueueRemoval private constructor(
    private val item: MediaItem,
    private val uid: Any,
    private val natural: List<Any>,
    private val shuffled: List<Any>,
) {
    private var consumed = false

    fun undo(connection: PlayerConnection) {
        val player = connection.player
        if (consumed || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
        val timeline = player.currentTimeline
        val current = timeline.uids(false)
        val at = restorePosition(natural, uid, current) ?: return
        val order = timeline.uids(true)
        val shuffleAt = restorePosition(shuffled, uid, order) ?: return
        val indices = current.withIndex().associate { it.value to if (it.index < at) it.index else it.index + 1 }
        val restored = order.map { indices.getValue(it) }.toMutableList().apply { add(shuffleAt, at) }
        consumed = true
        player.addMediaItem(at, item)
        val local = connection.service.localPlayer
        if (local.mediaItemCount == restored.size &&
            local.currentTimeline.uids(false) == player.currentTimeline.uids(false)
        ) local.setShuffleOrder(DefaultShuffleOrder(restored.toIntArray(), System.nanoTime()))
    }

    companion object {
        fun capture(player: Player, uid: Any): QueueRemoval? {
            val timeline = player.currentTimeline
            val natural = timeline.uids(false)
            val at = natural.indexOf(uid)
            if (at < 0 || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return null
            return QueueRemoval(player.getMediaItemAt(at), uid, natural, timeline.uids(true))
        }
    }
}
