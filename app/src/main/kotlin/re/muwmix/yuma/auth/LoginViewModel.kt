/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.auth

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import re.muwmix.yuma.innertube.PlaybackAuthState
import timber.log.Timber
import javax.inject.Inject

sealed interface LoginScreenState {
    data object Loading : LoginScreenState

    data class Success(
        val account: LoginAccountUiModel,
    ) : LoginScreenState

    data object Empty : LoginScreenState

    data class Error(
        val error: LoginError,
    ) : LoginScreenState
}

@Immutable
data class LoginAccountUiModel(
    val name: String,
    val email: String,
    val channelHandle: String,
    val dataSyncId: String,
)

enum class LoginError {
    MissingDataSyncId,
    LoginFailed,
}

sealed interface LoginEvent {
    data object Completed : LoginEvent
}

@HiltViewModel
class LoginViewModel
    @Inject
    constructor(
        private val completeYouTubeLogin: CompleteYouTubeLoginUseCase,
    ) : ViewModel() {
        private val _screenState = MutableStateFlow<LoginScreenState>(LoginScreenState.Empty)
        val screenState: StateFlow<LoginScreenState> = _screenState.asStateFlow()

        private val _events = Channel<LoginEvent>(Channel.BUFFERED)
        val events = _events.receiveAsFlow()

        private var loginJob: Job? = null
        private var pending = PlaybackAuthState.EMPTY

        fun resetFailedLogin() {
            if (_screenState.value !is LoginScreenState.Error) return
            // An explicit retry can return exactly the same session as the failed attempt.
            pending = PlaybackAuthState.EMPTY
            _screenState.value = LoginScreenState.Empty
        }

        fun onLoginPageCaptured(
            cookie: String,
            visitorData: String?,
            dataSyncId: String?,
            poToken: String?,
            accountIndex: Int? = null,
        ) {
            if (_screenState.value is LoginScreenState.Success) return
            val previous = pending
            val sameAccount = cookie == previous.cookie &&
                (accountIndex == null || previous.accountIndex == null || previous.accountIndex == accountIndex)
            val state = PlaybackAuthState(
                cookie = cookie,
                visitorData = visitorData ?: previous.visitorData.takeIf { sameAccount },
                dataSyncId = dataSyncId ?: previous.dataSyncId.takeIf { sameAccount },
                poToken = poToken ?: previous.poToken.takeIf { sameAccount },
                accountIndex = accountIndex ?: previous.accountIndex.takeIf { sameAccount },
            ).normalized()
            if (!state.hasLoginCookie || state == previous) return
            pending = state
            loginJob?.cancel()
            loginJob =
                viewModelScope.launch {
                    _screenState.value = LoginScreenState.Loading
                    completeYouTubeLogin(state).onSuccess { session ->
                        _screenState.value =
                            LoginScreenState.Success(
                                LoginAccountUiModel(
                                    name = session.accountName,
                                    email = session.accountEmail,
                                    channelHandle = session.accountChannelHandle,
                                    dataSyncId = session.authState.dataSyncId.orEmpty(),
                                ),
                            )
                        _events.send(LoginEvent.Completed)
                    }.onFailure { throwable ->
                        Timber.e(throwable, "Failed to complete YouTube login")
                        _screenState.value =
                            LoginScreenState.Error(
                                if (throwable is MissingYouTubeDataSyncIdException) {
                                    LoginError.MissingDataSyncId
                                } else {
                                    LoginError.LoginFailed
                                },
                            )
                    }
                }
        }
    }
