/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.ui.screens.login

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.delay
import re.muwmix.yuma.R
import re.muwmix.yuma.auth.LoginError
import re.muwmix.yuma.auth.LoginEvent
import re.muwmix.yuma.auth.LoginScreenState
import re.muwmix.yuma.auth.LoginViewModel
import re.muwmix.yuma.ui.utils.backToMain
import re.muwmix.yuma.utils.getCleanChromeUserAgent
import re.muwmix.yuma.utils.keepScrollGestures

const val LOGIN_ROUTE = "login"
const val LOGIN_URL_ARGUMENT = "url"

fun buildLoginRoute(startUrl: String? = null): String {
    val resolvedUrl = startUrl?.trim().takeUnless { it.isNullOrBlank() } ?: return LOGIN_ROUTE
    return "$LOGIN_ROUTE?$LOGIN_URL_ARGUMENT=${Uri.encode(resolvedUrl)}"
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    navController: NavController,
    startUrl: String? = null,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val loginSuccessMessage = stringResource(R.string.login_success)
    var webView by remember { mutableStateOf<WebView?>(null) }
    val loginState by viewModel.screenState.collectAsStateWithLifecycle()
    var attempt by remember { mutableIntStateOf(0) }
    var pageState by remember(attempt) { mutableStateOf(LoginPageState.Loading) }

    LaunchedEffect(webView, pageState) {
        if (webView != null && pageState == LoginPageState.Loading) {
            delay(30_000L)
            if (pageState == LoginPageState.Loading) pageState = LoginPageState.TimedOut
        }
    }

    LaunchedEffect(viewModel, loginSuccessMessage) {
        viewModel.events.collect { event ->
            when (event) {
                LoginEvent.Completed -> {
                    Toast.makeText(context, loginSuccessMessage, Toast.LENGTH_SHORT).show()
                    navController.navigateUp()
                }
            }
        }
    }
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = {
            val error = when (val state = loginState) {
                is LoginScreenState.Error -> when (state.error) {
                    LoginError.MissingDataSyncId -> R.string.youtube_login_missing_channel
                    LoginError.LoginFailed -> R.string.youtube_login_verification_failed
                }
                LoginScreenState.Empty -> when (pageState) {
                    LoginPageState.Failed -> R.string.youtube_login_load_failed
                    LoginPageState.TimedOut -> R.string.youtube_login_timeout
                    else -> null
                }
                else -> null
            }
            if (error != null) {
                Snackbar(
                    modifier = Modifier.padding(16.dp).imePadding(),
                    action = {
                        TextButton(onClick = {
                            viewModel.resetFailedLogin()
                            attempt++
                        }) { Text(stringResource(R.string.retry)) }
                    },
                ) { Text(stringResource(error)) }
            }
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.login)) },
                navigationIcon = {
                    re.muwmix.yuma.ui.component.YumaBackButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { innerPadding ->
        key(attempt) {
            AndroidView(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding(),
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(0)
                        keepScrollGestures()
                        webViewClient = YouTubeLoginWebViewClient(viewModel) { state ->
                            // Chromium can commit its own error page after reporting a failed request.
                            if (pageState != LoginPageState.Failed || state != LoginPageState.Visible) {
                                pageState = state
                            }
                        }
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            userAgentString = getCleanChromeUserAgent(context)
                        }
                        loadUrl(loginWebUrl(startUrl) ?: DEFAULT_LOGIN_URL)
                        webView = this
                    }
                },
                onRelease = { view ->
                    (view.webViewClient as? YouTubeLoginWebViewClient)?.cancelExtraction(view)
                    view.stopLoading()
                    view.destroy()
                    if (webView === view) webView = null
                },
            )
        }
    }

    BackHandler(enabled = webView?.canGoBack() == true) {
        webView?.goBack()
    }
}
