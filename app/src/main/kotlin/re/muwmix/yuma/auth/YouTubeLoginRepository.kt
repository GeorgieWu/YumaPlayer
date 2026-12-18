/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import re.muwmix.yuma.constants.YouTubeAccountIndexKey
import re.muwmix.yuma.utils.YTPlayerUtils
import kotlinx.coroutines.withContext
import re.muwmix.yuma.constants.AccountChannelHandleKey
import re.muwmix.yuma.constants.AccountEmailKey
import re.muwmix.yuma.constants.AccountNameKey
import re.muwmix.yuma.constants.DataSyncIdKey
import re.muwmix.yuma.constants.InnerTubeCookieKey
import re.muwmix.yuma.constants.SavedAccountsKey
import re.muwmix.yuma.constants.SelectedYtmPlaylistsKey
import re.muwmix.yuma.constants.VisitorDataKey
import re.muwmix.yuma.constants.YtmSyncKey
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.AccountInfo
import re.muwmix.yuma.innertube.utils.hasYouTubeLoginCookie
import re.muwmix.yuma.utils.SavedAccount
import re.muwmix.yuma.utils.dataStore
import re.muwmix.yuma.utils.decodeSavedAccounts
import re.muwmix.yuma.utils.encodeSavedAccounts
import re.muwmix.yuma.constants.LoginPoTokenKey
import re.muwmix.yuma.utils.toPlaybackAuthState
import javax.inject.Inject
import javax.inject.Singleton

data class YouTubeLoginSession(
    val authState: PlaybackAuthState,
    val accountName: String,
    val accountEmail: String,
    val accountChannelHandle: String,
)

class MissingYouTubeDataSyncIdException : IllegalStateException("YouTube DataSyncId is missing")

@Singleton
class YouTubeLoginRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        suspend fun completeLogin(state: PlaybackAuthState): Result<YouTubeLoginSession> =
            withContext(Dispatchers.IO) {
                runCatchingPreservingCancellation {
                    val initial = state.normalized().withAccountIndex()
                    check(initial.hasLoginCookie) { "YouTube login cookie is missing" }
                    val resolvedAuthState = initial.copy(dataSyncId = resolveRequiredDataSyncId(initial))
                    val accountInfo = YouTube.accountInfo(resolvedAuthState).getOrThrow()
                    persistLoginSession(
                        authState = resolvedAuthState,
                        accountInfo = accountInfo,
                    )

                    YouTubeLoginSession(
                        authState = resolvedAuthState,
                        accountName = accountInfo.name,
                        accountEmail = accountInfo.email.orEmpty(),
                        accountChannelHandle = accountInfo.channelHandle.orEmpty(),
                    )
                }
            }

        suspend fun switchSavedAccount(account: SavedAccount): Result<PlaybackAuthState> =
            withContext(Dispatchers.IO) {
                runCatchingPreservingCancellation {
                    check(hasYouTubeLoginCookie(account.innerTubeCookie)) { "Saved account login cookie is missing" }

                    val initialAuthState =
                        PlaybackAuthState(
                            cookie = account.innerTubeCookie,
                            visitorData = account.visitorData,
                            dataSyncId = account.dataSyncId,
                            accountIndex = account.accountIndex,
                        ).normalized().withAccountIndex()
                    val resolvedDataSyncId = resolveRequiredDataSyncId(initialAuthState)
                    val saved = context.dataStore.edit { preferences ->
                        preferences.remove(LoginPoTokenKey)
                        preferences.putAccountIndex(initialAuthState.accountIndex)
                        preferences[InnerTubeCookieKey] = account.innerTubeCookie
                        account.visitorData
                            .normalizeAuthValue()
                            ?.let { preferences[VisitorDataKey] = it }
                            ?: preferences.remove(VisitorDataKey)
                        preferences[DataSyncIdKey] = resolvedDataSyncId
                        preferences[AccountNameKey] = account.name
                        preferences[AccountEmailKey] = account.email
                        preferences[AccountChannelHandleKey] = account.channelHandle
                        preferences[YtmSyncKey] = account.ytmSync
                        preferences[SelectedYtmPlaylistsKey] = account.selectedYtmPlaylists

                        val savedAccounts = decodeSavedAccounts(preferences[SavedAccountsKey].orEmpty())
                        val repairedAccounts =
                            savedAccounts.map { savedAccount ->
                                if (savedAccount.id == account.id) {
                                    savedAccount.copy(dataSyncId = resolvedDataSyncId, accountIndex = initialAuthState.accountIndex)
                                } else {
                                    savedAccount
                                }
                            }
                        if (repairedAccounts != savedAccounts) {
                            preferences[SavedAccountsKey] = encodeSavedAccounts(repairedAccounts)
                        }
                    }

                    activate(saved.toPlaybackAuthState())
                }
            }

        private suspend fun PlaybackAuthState.withAccountIndex(): PlaybackAuthState {
            if (accountIndex != null || !hasLoginCookie) return this
            val index = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                runCatchingPreservingCancellation { YouTube.accountSessionIndex(this@withAccountIndex) }.getOrNull()
            }
            return copy(accountIndex = index)
        }

        private fun androidx.datastore.preferences.core.MutablePreferences.putAccountIndex(index: Int?) {
            if (index == null) remove(YouTubeAccountIndexKey) else this[YouTubeAccountIndexKey] = index
        }

        private fun activate(state: PlaybackAuthState): PlaybackAuthState {
            YouTube.authState = state
            YTPlayerUtils.clearPlaybackAuthCaches()
            return state
        }

        private suspend fun persistLoginSession(
            authState: PlaybackAuthState,
            accountInfo: AccountInfo,
        ) {
            val dataSyncId = authState.dataSyncId ?: throw MissingYouTubeDataSyncIdException()
            val saved = context.dataStore.edit { preferences ->
                preferences.putAccountIndex(authState.accountIndex)
                authState.poToken?.let { preferences[LoginPoTokenKey] = it } ?: preferences.remove(LoginPoTokenKey)
                preferences[InnerTubeCookieKey] = authState.cookie.orEmpty()
                authState.visitorData
                    ?.let { preferences[VisitorDataKey] = it }
                    ?: preferences.remove(VisitorDataKey)
                preferences[DataSyncIdKey] = dataSyncId
                preferences[AccountNameKey] = accountInfo.name
                preferences[AccountEmailKey] = accountInfo.email.orEmpty()
                preferences[AccountChannelHandleKey] = accountInfo.channelHandle.orEmpty()
            }
            activate(saved.toPlaybackAuthState())
        }

        private suspend fun resolveRequiredDataSyncId(candidate: PlaybackAuthState): String {
            val networkDataSyncId =
                YouTube
                    .accountDataSyncId(candidate)
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                    .normalizeDataSyncId()

            return networkDataSyncId
                ?: candidate.dataSyncId
                ?: throw MissingYouTubeDataSyncIdException()
        }
    }

class CompleteYouTubeLoginUseCase
    @Inject
    constructor(
        private val repository: YouTubeLoginRepository,
    ) {
        suspend operator fun invoke(state: PlaybackAuthState): Result<YouTubeLoginSession> =
            repository.completeLogin(state)
    }

class SwitchSavedYouTubeAccountUseCase
    @Inject
    constructor(
        private val repository: YouTubeLoginRepository,
    ) {
        suspend operator fun invoke(account: SavedAccount): Result<PlaybackAuthState> = repository.switchSavedAccount(account)
    }

private suspend inline fun <T> runCatchingPreservingCancellation(crossinline block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (throwable: Throwable) {
        if (throwable is CancellationException) throw throwable
        Result.failure(throwable)
    }

private fun String?.normalizeAuthValue(): String? {
    val trimmed = this?.trim()
    return trimmed?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}

private fun String?.normalizeDataSyncId(): String? = PlaybackAuthState(dataSyncId = this).normalized().dataSyncId
