/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.utils

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import re.muwmix.yuma.constants.AccountChannelHandleKey
import re.muwmix.yuma.constants.AccountEmailKey
import re.muwmix.yuma.constants.AccountNameKey
import re.muwmix.yuma.constants.DataSyncIdKey
import re.muwmix.yuma.constants.YouTubeAccountIndexKey
import re.muwmix.yuma.constants.InnerTubeCookieKey
import re.muwmix.yuma.constants.PoTokenGvsKey
import re.muwmix.yuma.constants.PoTokenKey
import re.muwmix.yuma.constants.LoginPoTokenKey
import re.muwmix.yuma.constants.PoTokenPlayerKey
import re.muwmix.yuma.constants.PoTokenSourceUrlKey
import re.muwmix.yuma.constants.VisitorDataKey
import re.muwmix.yuma.constants.WebClientPoTokenEnabledKey
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.utils.resolver.PlaybackAuthCoordinator

fun Preferences.toPlaybackAuthState(): PlaybackAuthState =
    PlaybackAuthState(
        cookie = this[InnerTubeCookieKey],
        visitorData = this[VisitorDataKey],
        dataSyncId = this[DataSyncIdKey],
        accountIndex = this[YouTubeAccountIndexKey],
        poToken = this[PoTokenKey] ?: this[LoginPoTokenKey],
        poTokenGvs = this[PoTokenGvsKey],
        poTokenPlayer = this[PoTokenPlayerKey],
        webClientPoTokenEnabled = this[WebClientPoTokenEnabledKey] ?: false,
    ).normalized()

fun MutablePreferences.clearPlaybackAuthSession(clearAccountIdentity: Boolean = true) {
    remove(InnerTubeCookieKey)
    remove(YouTubeAccountIndexKey)
    remove(LoginPoTokenKey)
    remove(VisitorDataKey)
    remove(DataSyncIdKey)
    remove(PoTokenKey)
    remove(PoTokenGvsKey)
    remove(PoTokenPlayerKey)
    remove(PoTokenSourceUrlKey)
    if (clearAccountIdentity) {
        remove(AccountNameKey)
        remove(AccountEmailKey)
        remove(AccountChannelHandleKey)
    }
}

fun MutablePreferences.clearPlaybackLoginContext() {
    remove(DataSyncIdKey)
    remove(LoginPoTokenKey)
}

fun MutablePreferences.putLegacyPoToken(value: String?) {
    remove(LoginPoTokenKey)
    val normalized = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    if (normalized == null) {
        remove(PoTokenKey)
    } else {
        this[PoTokenKey] = normalized
    }
    remove(PoTokenGvsKey)
    remove(PoTokenPlayerKey)
}

suspend fun Context.resetPlaybackLoginContext(): PlaybackAuthState {
    dataStore.edit { preferences ->
        preferences.clearPlaybackLoginContext()
    }
    val authState = dataStore.data.first().toPlaybackAuthState()
    YouTube.authState = authState
    YTPlayerUtils.clearPlaybackAuthCaches()
    return authState
}

suspend fun <T> Context.withPlaybackAuthRepair(block: suspend () -> Result<T>): Result<T> {
    val initialAuthState = YouTube.currentPlaybackAuthState()
    var result = block()
    val failure = result.exceptionOrNull()
    if (failure is InvalidPlaybackLoginContextException && initialAuthState.hasPlaybackLoginContext) {
        val refreshed = try {
            PlaybackAuthCoordinator.refreshPlaybackChannel(failure.videoId, initialAuthState)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
        if (refreshed.dataSyncId != initialAuthState.dataSyncId) result = block()
    }
    if (result.isSuccess) {
        persistPlaybackAuthRepair(
            initialAuthState = initialAuthState,
            repairedAuthState = YouTube.currentPlaybackAuthState(),
        )
    }
    return result
}

private suspend fun Context.persistPlaybackAuthRepair(
    initialAuthState: PlaybackAuthState,
    repairedAuthState: PlaybackAuthState,
) {
    if (initialAuthState.cookie != repairedAuthState.cookie || initialAuthState.accountIndex != repairedAuthState.accountIndex) return
    if (initialAuthState.fingerprint == repairedAuthState.fingerprint) return

    dataStore.edit { preferences ->
        val saved = preferences.toPlaybackAuthState()
        if (saved.cookie != initialAuthState.cookie || saved.accountIndex != initialAuthState.accountIndex ||
            saved.dataSyncId != initialAuthState.dataSyncId
        ) return@edit
        repairedAuthState.visitorData
            ?.takeIf { it.isNotBlank() && it != initialAuthState.visitorData }
            ?.let { preferences[VisitorDataKey] = it }
        repairedAuthState.dataSyncId
            ?.takeIf { it.isNotBlank() && it != initialAuthState.dataSyncId }
            ?.let { preferences[DataSyncIdKey] = it }
    }
}
