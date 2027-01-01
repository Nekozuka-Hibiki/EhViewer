package com.hippo.ehviewer.ui.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.util.CookieLogin
import com.hippo.ehviewer.util.LoginCookieData
import com.hippo.ehviewer.util.getTextFromClipboard

@Composable
fun CookieSignInDialog(
    onDismiss: () -> Unit,
    onSignIn: (LoginCookieData) -> Unit,
) {
    val context = LocalContext.current
    val memberId = rememberTextFieldState()
    val passHash = rememberTextFieldState()
    val igneous = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    val missingFields = stringResource(R.string.cookie_login_missing_fields)
    val invalidClipboard = stringResource(R.string.cookie_login_invalid_clipboard)

    fun fill(data: LoginCookieData) {
        memberId.setTextAndPlaceCursorAtEnd(data.memberId)
        passHash.setTextAndPlaceCursorAtEnd(data.passHash)
        igneous.setTextAndPlaceCursorAtEnd(data.igneous.orEmpty())
        error = null
    }

    fun pasteFromClipboard(): LoginCookieData? {
        val parsed = getTextFromClipboard(context)?.let(CookieLogin::parse)
        if (parsed == null) {
            error = invalidClipboard
            return null
        }
        fill(parsed)
        return parsed
    }

    fun submit() {
        val member = memberId.text.toString().trim()
        val hash = passHash.text.toString().trim()
        if (member.isEmpty() || hash.isEmpty()) {
            error = missingFields
            return
        }
        onSignIn(LoginCookieData(member, hash, CookieLogin.normalizeIgneous(igneous.text.toString())))
    }

    LaunchedEffect(Unit) {
        getTextFromClipboard(context)?.let(CookieLogin::parse)?.let(::fill)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.cookie_login_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.cookie_login_explain),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    state = memberId,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = "ipb_member_id") },
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    state = passHash,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = "ipb_pass_hash") },
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    state = igneous,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(R.string.cookie_login_igneous_label)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
                error?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { pasteFromClipboard() }, shapes = ButtonDefaults.shapes()) {
                        Text(text = stringResource(R.string.cookie_login_paste))
                    }
                    TextButton(onClick = { pasteFromClipboard()?.let(onSignIn) }, shapes = ButtonDefaults.shapes()) {
                        Text(text = stringResource(R.string.cookie_login_paste_and_sign_in))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(R.string.sign_in))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(android.R.string.cancel))
            }
        },
    )
}
