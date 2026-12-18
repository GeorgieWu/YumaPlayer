/*
 * YumaPlayer (2026) | Original work by MuwMix / GPL-3.0 License
 */

package re.muwmix.yuma.audiodsp

import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import java.util.IdentityHashMap

class DualForwardingPlayer(
    private val playerA: Player,
) : ForwardingPlayer(playerA) {
    var activePlayer: Player = playerA
        private set

    private val registered = IdentityHashMap<Player.Listener, Unit>()

    override fun addListener(listener: Player.Listener) {
        if (registered.containsKey(listener)) return
        super.addListener(listener)
        registered[listener] = Unit
    }

    override fun removeListener(listener: Player.Listener) {
        registered.remove(listener)
        super.removeListener(listener)
    }

    fun attachPlayer(newPlayer: Player) {
        if (activePlayer === newPlayer) return
        val listeners = registered.keys.toList()
        for (listener in listeners) super.removeListener(listener)
        playerField.set(this, newPlayer)
        activePlayer = newPlayer
        for (listener in listeners) super.addListener(listener)

        val events = Player.Events(
            FlagSet.Builder().addAll(
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_AVAILABLE_COMMANDS_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
            ).build(),
        )
        for (listener in listeners) {
            if (activePlayer !== newPlayer) return
            if (!registered.containsKey(listener)) continue
            listener.onTimelineChanged(currentTimeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            listener.onMediaItemTransition(currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            listener.onPlaybackParametersChanged(playbackParameters)
            listener.onPlaybackStateChanged(playbackState)
            listener.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            listener.onIsPlayingChanged(isPlaying)
            listener.onAvailableCommandsChanged(availableCommands)
            listener.onShuffleModeEnabledChanged(shuffleModeEnabled)
            listener.onRepeatModeChanged(repeatMode)
            if (registered.containsKey(listener)) listener.onEvents(this, events)
        }
    }

    companion object {
        private val playerField =
            ForwardingPlayer::class.java.getDeclaredField("player").apply {
                isAccessible = true
            }
    }
}

enum class PlayerRole {
    MASTER,
    STANDBY,
}

data class DualPlayerRoleHolder(
    var playerA: PlayerRole = PlayerRole.MASTER,
    var playerB: PlayerRole = PlayerRole.STANDBY,
) {
    fun swap() {
        val temp = playerA
        playerA = playerB
        playerB = temp
    }

    fun reset() {
        playerA = PlayerRole.MASTER
        playerB = PlayerRole.STANDBY
    }
}

fun shouldUseLegacyPath(durationMs: Long): Boolean = durationMs <= 0L
