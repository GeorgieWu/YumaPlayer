package re.muwmix.yuma.ui.screens.login

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import re.muwmix.yuma.auth.CompleteYouTubeLoginUseCase
import re.muwmix.yuma.auth.LoginScreenState
import re.muwmix.yuma.auth.LoginViewModel
import re.muwmix.yuma.auth.YouTubeLoginSession
import re.muwmix.yuma.innertube.PlaybackAuthState

@OptIn(ExperimentalCoroutinesApi::class)
class LoginSessionCaptureTest {
    private val dispatcher = StandardTestDispatcher()
    private val login = mockk<CompleteYouTubeLoginUseCase>()
    private val model = LoginViewModel(login)
    private val success = Result.success(
        YouTubeLoginSession(PlaybackAuthState(cookie = "SAPISID=cookie", dataSyncId = "channel"), "user", "", ""),
    )

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun identicalSessionIsRetriedOnlyAfterExplicitRetry() = runTest(dispatcher) {
        coEvery { login(any()) } returns Result.failure<YouTubeLoginSession>(IllegalStateException()) andThen success
        repeat(2) {
            model.onLoginPageCaptured("SAPISID=cookie", "visitor", "channel", null)
            runCurrent()
        }
        assertTrue(model.screenState.value is LoginScreenState.Error)
        coVerify(exactly = 1) { login(any()) }

        model.resetFailedLogin()
        model.onLoginPageCaptured("SAPISID=cookie", "visitor", "channel", null)
        runCurrent()
        assertTrue(model.screenState.value is LoginScreenState.Success)
        coVerify(exactly = 2) { login(any()) }
    }

    @Test
    fun lateIdRestartsPendingVerificationOnlyOnce() = runTest(dispatcher) {
        var cancelled = false
        coEvery { login(match { it.cookie == "SAPISID=cookie" && it.dataSyncId == null }) } coAnswers {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        coEvery { login(match { it.dataSyncId == "channel" }) } returns success
        model.onLoginPageCaptured("SAPISID=cookie", "visitor", null, null)
        runCurrent()
        repeat(3) { model.onLoginPageCaptured("SAPISID=cookie", "visitor", "channel", null) }
        runCurrent()
        assertTrue(cancelled)
        assertTrue(model.screenState.value is LoginScreenState.Success)
        coVerify(exactly = 2) { login(any()) }
    }

    @Test
    fun sessionIndexChangesWithTheSameCookieDropOldChannel() = runTest(dispatcher) {
        coEvery { login(match { it.accountIndex == 0 }) } coAnswers { awaitCancellation() }
        coEvery { login(match { it.accountIndex == 1 && it.dataSyncId == null }) } returns success
        model.onLoginPageCaptured("SAPISID=cookie", "visitor", "old", null, 0)
        runCurrent()
        model.onLoginPageCaptured("SAPISID=cookie", null, null, null, 1)
        runCurrent()
        assertTrue(model.screenState.value is LoginScreenState.Success)
    }

    @Test
    fun newCookieDoesNotReusePreviousPageId() = runTest(dispatcher) {
        coEvery { login(match { it.cookie == "SAPISID=first" }) } coAnswers { awaitCancellation() }
        coEvery { login(match { it.cookie == "SAPISID=second" && it.visitorData == null && it.dataSyncId == null }) } returns success
        model.onLoginPageCaptured("SAPISID=first", "visitor", "old", null)
        runCurrent()
        model.onLoginPageCaptured("SAPISID=second", null, null, null)
        runCurrent()
        assertTrue(model.screenState.value is LoginScreenState.Success)
        coVerify(exactly = 1) { login(match { it.cookie == "SAPISID=second" && it.visitorData == null && it.dataSyncId == null }) }
    }
}
