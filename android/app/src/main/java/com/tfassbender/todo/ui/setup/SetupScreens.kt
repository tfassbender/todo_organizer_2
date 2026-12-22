package com.tfassbender.todo.ui.setup

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.tfassbender.todo.ui.SessionState
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

@Composable
private fun CenteredCard(title: String, subtitle: String?, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("TODO", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = AppColors.text)
            Text(title, style = AppType.title)
            if (subtitle != null) Text(subtitle, style = AppType.small)
            content()
        }
    }
}

@Composable
fun Message(text: String?, color: androidx.compose.ui.graphics.Color) {
    if (text != null) Text(text, style = AppType.body.copy(color = color))
}

@Composable
fun LoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun SetupScreen(state: SessionState.Setup, onConnect: (String) -> Unit, onCancel: () -> Unit) {
    var url by rememberSaveable(state.url) { mutableStateOf(state.url) }
    CenteredCard("Connect to your server", "The address you open the TODO web app at.") {
        OutlinedTextField(
            value = url, onValueChange = { url = it }, label = { Text("Server address") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onConnect(url) }),
        )
        Message(state.error, AppColors.error)
        Button(onClick = { onConnect(url) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Connect")
        }
        if (state.canCancel) {
            BackHandler(onBack = onCancel)
            TextButton(onClick = onCancel, enabled = !state.busy) { Text("Cancel") }
        }
    }
}

@Composable
fun OfflineScreen(state: SessionState.Offline, onRetry: () -> Unit, onChangeServer: () -> Unit) {
    CenteredCard("Offline", state.serverUrl) {
        Message(state.message, AppColors.error)
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
        TextButton(onClick = onChangeServer) { Text("Change server") }
    }
}

@Composable
fun LoginScreen(state: SessionState.Login, onLogin: (String, String) -> Unit, onChangeServer: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    fun openInBrowser(page: String) = context.startActivity(Intent(Intent.ACTION_VIEW, (state.serverUrl + page).toUri()))

    CenteredCard("Log in", state.serverUrl) {
        Message(state.info, AppColors.textMuted)
        OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onLogin(email, password) }),
        )
        Message(state.error, AppColors.error)
        Button(onClick = { onLogin(email, password) }, enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Log in")
        }
        // registration and password reset need the mails' links anyway, so they happen in the browser
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            if (state.registrationOpen) TextButton(onClick = { openInBrowser("register.html") }) { Text("Create account") }
            TextButton(onClick = { openInBrowser("reset-password.html") }) { Text("Forgot password?") }
        }
        TextButton(onClick = onChangeServer) { Text("Change server") }
    }
}
