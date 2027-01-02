package com.cloudnest.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cloudnest.app.R

private enum class LoginMode(val label: Int) { Password(R.string.login_password), Cookie(R.string.cookie) }

@Composable
internal fun AccountLoginDialog(title: String, ready: Boolean, authenticating: Boolean, error: String?,
    clearError: () -> Unit, passwordLogin: () -> Unit, cookieLogin: (String) -> Unit, close: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var mode by rememberSaveable { mutableStateOf(LoginMode.Password) }
    val cookie = remember { TextFieldState() }
    val enabled = ready && !authenticating && (mode == LoginMode.Password || cookie.text.isNotBlank())
    val submit = {
        if (enabled) when (mode) {
            LoginMode.Password -> passwordLogin()
            LoginMode.Cookie -> cookieLogin(cookie.text.toString())
        }
    }
    ActionDialog(close, colors.usesDarkSurfaces) {
        ActionDialogHeading(title, Icons.Outlined.CloudQueue, colors.primaryContainer, colors.onPrimaryContainer)
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PillTabs(LoginMode.entries.map { stringResource(it.label) }, mode.ordinal, onSelect = { index ->
                val option = LoginMode.entries[index]
                if (mode != option) {
                    clearError()
                    mode = option
                }
            }, enabled = !authenticating)
            Text(stringResource(if (mode == LoginMode.Password) R.string.login_password_help else R.string.login_cookie_help),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (mode == LoginMode.Cookie) {
                val label = stringResource(R.string.cookie)
                OutlinedSecureTextField(cookie, Modifier.fillMaxWidth().semantics { contentDescription = label },
                    placeholder = { Text(stringResource(R.string.cookie_example)) },
                    shape = MaterialTheme.shapes.small, textObfuscationMode = TextObfuscationMode.Hidden,
                    enabled = !authenticating, keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    onKeyboardAction = { submit() })
            }
            if (authenticating) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != null) Text(error, color = colors.error, style = MaterialTheme.typography.bodyMedium)
        }
        ActionDialogButtons(stringResource(R.string.cancel), stringResource(R.string.login), close, submit, enabled,
            colors.surfaceContainerHigh, colors.onSurface, colors.primary, colors.onPrimary)
    }
}
