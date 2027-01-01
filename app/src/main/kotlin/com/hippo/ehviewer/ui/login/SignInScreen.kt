package com.hippo.ehviewer.ui.login

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.ehviewer.core.network.EhCookieStore
import com.ehviewer.core.network.IdentityCookies
import com.ehviewer.core.preferences.edit
import com.ehviewer.core.ui.util.LocalWindowSizeClass
import com.ehviewer.core.ui.util.ifTrueThen
import com.ehviewer.core.ui.util.isExpanded
import com.ehviewer.core.ui.util.thenIf
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.withUIContext
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.WebViewSignInScreenDestination
import com.hippo.ehviewer.ui.openBrowser
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.util.LoginCookieData
import com.hippo.ehviewer.util.displayString
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.Job
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.navigate
import moe.tarsin.snackbar

@Destination<RootGraph>(start = true)
@Composable
fun AnimatedVisibilityScope.SignInScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val windowSizeClass = LocalWindowSizeClass.current
    val focusManager = LocalFocusManager.current
    var isProgressIndicatorVisible by remember { mutableStateOf(false) }
    var showUsernameError by rememberSaveable { mutableStateOf(false) }
    var showPasswordError by rememberSaveable { mutableStateOf(false) }
    val username = rememberTextFieldState()
    val password = rememberTextFieldState()
    var passwordHidden by rememberSaveable { mutableStateOf(true) }
    var signInJob by remember { mutableStateOf<Job?>(null) }
    var savedIdentity by remember { mutableStateOf(EhCookieStore.identityCookies()) }
    var showCookieDialog by rememberSaveable { mutableStateOf(false) }
    val cookieSignOutFirst = stringResource(R.string.cookie_login_sign_out_first)

    fun signIn() {
        if (signInJob?.isActive == true) return
        val identity = EhCookieStore.identityCookies()
        if (identity == IdentityCookies.Present) {
            focusManager.clearFocus()
            navigate(WebViewSignInScreenDestination)
            return
        }
        if (identity == IdentityCookies.Missing && username.text.isEmpty()) {
            showUsernameError = true
            return
        } else {
            showUsernameError = false
        }
        if (identity == IdentityCookies.Missing && password.text.isEmpty()) {
            showPasswordError = true
            return
        } else {
            showPasswordError = false
        }
        focusManager.clearFocus()
        isProgressIndicatorVisible = true

        val user = username.text.toString()
        val secret = password.text.toString()
        signInJob = launchIO {
            val result = try {
                runSuspendCatching {
                    changeSession {
                        if (EhCookieStore.identityCookies() != IdentityCookies.Missing) throw NotLoggedInException()
                        postLogin(EhEngine.signIn(user, secret))
                    }
                }
            } finally {
                isProgressIndicatorVisible = false
            }
            result.onFailure {
                savedIdentity = EhCookieStore.identityCookies()
                withUIContext {
                    focusManager.clearFocus()
                    awaitConfirmationOrCancel(
                        confirmText = R.string.get_it,
                        title = R.string.sign_in_failed,
                        showCancelButton = false,
                        text = {
                            Text(
                                """
                                ${it.displayString()}
                                ${stringResource(R.string.sign_in_failed_tip, stringResource(R.string.sign_in_via_webview))}
                                """.trimIndent(),
                            )
                        },
                    )
                }
            }
        }
    }

    fun cookieSignIn(data: LoginCookieData) {
        if (signInJob?.isActive == true) return
        showCookieDialog = false
        if (EhCookieStore.identityCookies() == IdentityCookies.Present) {
            launch { snackbar(cookieSignOutFirst) }
            return
        }
        focusManager.clearFocus()
        isProgressIndicatorVisible = true
        signInJob = launchIO {
            val result = try {
                runSuspendCatching {
                    changeSession { signInWithCookies(data) }
                }
            } finally {
                isProgressIndicatorVisible = false
            }
            result.onFailure {
                savedIdentity = EhCookieStore.identityCookies()
                withUIContext {
                    focusManager.clearFocus()
                    awaitConfirmationOrCancel(
                        confirmText = R.string.get_it,
                        title = R.string.sign_in_failed,
                        showCancelButton = false,
                        text = {
                            Text(
                                """
                                ${it.displayString()}
                                ${stringResource(R.string.sign_in_failed_tip, stringResource(R.string.sign_in_via_webview))}
                                """.trimIndent(),
                            )
                        },
                    )
                }
            }
        }
    }

    @Composable
    fun SavedSessionSignOut() {
        if (savedIdentity == IdentityCookies.Missing) return
        TextButton(
            enabled = !isProgressIndicatorVisible,
            onClick = {
                launch {
                    awaitConfirmationOrCancel(
                        confirmText = R.string.settings_eh_sign_out,
                        text = { Text(stringResource(R.string.sign_out_saved_session)) },
                    )
                    runSuspendCatching { signOutSession() }.onFailure { snackbar(it.displayString()) }
                    savedIdentity = EhCookieStore.identityCookies()
                }
            },
        ) {
            Text(stringResource(R.string.settings_eh_sign_out))
        }
    }

    @Composable
    fun UsernameAndPasswordTextField() {
        OutlinedTextField(
            state = username,
            modifier = Modifier.width(dimensionResource(id = com.hippo.ehviewer.R.dimen.single_max_width))
                .semantics { contentType = ContentType.Username }
                .thenIf(!showUsernameError) { padding(bottom = 16.dp) },
            label = { Text(stringResource(R.string.username)) },
            supportingText = showUsernameError.ifTrueThen { Text(stringResource(R.string.error_username_cannot_empty)) },
            trailingIcon = showUsernameError.ifTrueThen { Icon(imageVector = Icons.Filled.Info, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            lineLimits = TextFieldLineLimits.SingleLine,
            isError = showUsernameError,
        )
        OutlinedSecureTextField(
            state = password,
            modifier = Modifier.width(dimensionResource(id = com.hippo.ehviewer.R.dimen.single_max_width))
                .semantics { contentType = ContentType.Password }
                .thenIf(!showPasswordError) { padding(bottom = 16.dp) },
            label = { Text(stringResource(R.string.password)) },
            supportingText = showPasswordError.ifTrueThen { Text(stringResource(R.string.error_password_cannot_empty)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            onKeyboardAction = { signIn() },
            trailingIcon = {
                if (showPasswordError) {
                    Icon(imageVector = Icons.Filled.Info, contentDescription = null)
                } else {
                    IconButton(onClick = { passwordHidden = !passwordHidden }, shapes = IconButtonDefaults.shapes()) {
                        val visibilityIcon = if (passwordHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff
                        val visibilityDescription = stringResource(
                            id = if (passwordHidden) R.string.show_password else R.string.hide_password,
                        )
                        Icon(imageVector = visibilityIcon, contentDescription = visibilityDescription)
                    }
                }
            },
            isError = showPasswordError,
            textObfuscationMode = if (passwordHidden) TextObfuscationMode.RevealLastTyped else TextObfuscationMode.Visible,
        )
    }

    @Composable
    fun SignInLinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
        TextButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            modifier = modifier,
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(style = SpanStyle(textDecoration = TextDecoration.Underline)) {
                        append(text)
                    }
                },
                maxLines = 1,
            )
        }
    }

    @Composable
    fun SecondarySignInActions(modifier: Modifier = Modifier) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignInLinkButton(
                text = stringResource(id = R.string.sign_in_via_webview),
                onClick = { navigate(WebViewSignInScreenDestination) },
            )
            SignInLinkButton(
                text = stringResource(id = R.string.sign_in_via_cookies),
                onClick = { showCookieDialog = true },
            )
            SignInLinkButton(
                text = stringResource(id = R.string.guest_mode),
                onClick = {
                    // Guest mode browses E-Hentai, but that must not be stored
                    // as an explicit site choice: dropping the key keeps the
                    // SITE_E default while letting a later sign-in auto-switch
                    // to ExHentai when the account can access it.
                    Settings.edit {
                        it.remove(Settings.gallerySite)
                        it[Settings.needSignIn] = false
                    }
                },
            )
        }
    }

    Box(contentAlignment = Alignment.Center) {
        when {
            !windowSizeClass.isExpanded -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(id = com.hippo.ehviewer.R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier.padding(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)),
                    )
                    UsernameAndPasswordTextField()
                    SavedSessionSignOut()
                    Text(
                        text = stringResource(id = R.string.app_waring),
                        modifier = Modifier.widthIn(max = dimensionResource(id = com.hippo.ehviewer.R.dimen.single_max_width)).padding(top = 24.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(id = R.string.app_waring_2),
                        modifier = Modifier.widthIn(max = dimensionResource(id = com.hippo.ehviewer.R.dimen.single_max_width)).padding(top = 12.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(modifier = Modifier.height(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)))
                    Row(modifier = Modifier.padding(top = dimensionResource(com.hippo.ehviewer.R.dimen.keyline_margin))) {
                        FilledTonalButton(
                            onClick = { openBrowser(EhUrl.URL_REGISTER) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        ) {
                            Text(text = stringResource(id = R.string.register))
                        }
                        Button(
                            onClick = ::signIn,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        ) {
                            Text(text = stringResource(id = R.string.sign_in))
                        }
                    }
                    SecondarySignInActions(modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.width(dimensionResource(id = com.hippo.ehviewer.R.dimen.signinscreen_landscape_caption_frame_width)).padding(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(
                            painter = painterResource(id = com.hippo.ehviewer.R.drawable.ic_launcher_foreground),
                            contentDescription = null,
                            alignment = Alignment.Center,
                            modifier = Modifier.padding(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)),
                        )
                        Text(
                            text = stringResource(id = R.string.app_waring),
                            modifier = Modifier.widthIn(max = 360.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(id = R.string.app_waring_2),
                            modifier = Modifier.widthIn(max = 360.dp),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UsernameAndPasswordTextField()
                        SavedSessionSignOut()
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.Center) {
                            Button(
                                onClick = ::signIn,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(horizontal = 4.dp).width(128.dp),
                            ) {
                                Text(text = stringResource(id = R.string.sign_in))
                            }
                            FilledTonalButton(
                                onClick = { openBrowser(EhUrl.URL_REGISTER) },
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(horizontal = 4.dp).width(128.dp),
                            ) {
                                Text(text = stringResource(id = R.string.register))
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        SecondarySignInActions(modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
        }
        if (isProgressIndicatorVisible) {
            CircularWavyProgressIndicator()
        }
    }
    if (showCookieDialog) {
        CookieSignInDialog(
            onDismiss = { showCookieDialog = false },
            onSignIn = ::cookieSignIn,
        )
    }
}
