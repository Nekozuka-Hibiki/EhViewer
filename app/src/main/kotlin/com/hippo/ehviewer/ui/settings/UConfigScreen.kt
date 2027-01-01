package com.hippo.ehviewer.ui.settings

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ehviewer.core.i18n.R
import com.ehviewer.core.network.EhCookieStore
import com.ehviewer.core.util.launch
import com.google.accompanist.web.LoadingState
import com.google.accompanist.web.WebView
import com.google.accompanist.web.rememberWebViewState
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.util.setDefaultSettings
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import moe.tarsin.snackbar

private const val APPLY_JS = "(function(){var el=document.getElementById('apply');var btn=el&&el.children&&el.children[0];if(btn){btn.click();return true;}return false;})();"

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.UConfigScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val url = EhUrl.getUConfigUrl()
    val state = rememberWebViewState(url = url)
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.u_config)) },
                navigationIcon = { NavigationIcon() },
                actions = {
                    IconButton(
                        onClick = {
                            if (saving) return@IconButton
                            val wv = state.webView
                            if (wv == null) {
                                EhCookieStore.flush()
                                navigator.popBackStack()
                                return@IconButton
                            }
                            saving = true
                            scope.launch {
                                try {
                                    val submitted = suspendCancellableCoroutine { cont ->
                                        wv.evaluateJavascript(APPLY_JS) { result ->
                                            if (cont.isActive) cont.resume(result == "true")
                                        }
                                    }
                                    if (submitted) {
                                        withTimeoutOrNull(8_000L) {
                                            snapshotFlow { state.loadingState }.first { it is LoadingState.Loading }
                                            snapshotFlow { state.loadingState }.first { it is LoadingState.Finished }
                                        }
                                    }
                                    EhCookieStore.flush()
                                    navigator.popBackStack()
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        enabled = !saving,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(imageVector = Icons.Default.Check, contentDescription = stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { paddingValues ->
        WebView(
            state = state,
            modifier = Modifier.padding(paddingValues).fillMaxSize(),
            onCreated = { it.setDefaultSettings() },
        )
        val applyTip = stringResource(id = R.string.apply_tip)
        DisposableEffect(Unit) {
            launch { snackbar(applyTip) }
            onDispose {
                EhCookieStore.flush()
            }
        }
    }
}
