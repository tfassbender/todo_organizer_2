package com.tfassbender.todo.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.ui.SessionViewModel
import com.tfassbender.todo.ui.setup.Message
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/**
 * The user's account. Everything here ends the session, so it runs through [leaving], which saves the open file first.
 */
@Composable
fun AccountPage(account: SessionViewModel, user: User, serverUrl: String, leaving: (action: () -> Unit) -> Unit, onBack: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var confirmLogoutAll by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    // not saveable: passwords must not end up in the saved instance state
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var deletePassword by remember { mutableStateOf("") }

    fun end(action: (onError: (String) -> Unit) -> Unit) {
        error = null
        leaving { action { error = it } }
    }

    Page("Account", onBack) {
        // stays visible above the scrolling part
        Column(Modifier.padding(horizontal = 20.dp)) { Message(error, AppColors.error) }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(user.displayName, style = AppType.body)
            Text("${user.email}\n$serverUrl", style = AppType.small)
            Button(onClick = { leaving(account::logout) }, modifier = Modifier.fillMaxWidth()) { Text("Log out") }
            TextButton(onClick = { confirmLogoutAll = true }) { Text("Log out on all devices") }
            TextButton(onClick = { leaving(account::changeServer) }) { Text("Change server") }

            HorizontalDivider(color = AppColors.border)
            Text("Change password", style = AppType.section)
            Text("You have to log in again on all devices afterwards.", style = AppType.small)
            PasswordField(currentPassword, "Current password") { currentPassword = it }
            PasswordField(newPassword, "New password") { newPassword = it }
            PasswordField(repeated, "Repeat the new password") { repeated = it }
            Button(
                enabled = currentPassword.isNotEmpty() && newPassword.isNotEmpty() && repeated.isNotEmpty(),
                onClick = {
                    if (newPassword != repeated) error = "The new passwords don't match."
                    else end { onError -> account.changePassword(currentPassword, newPassword, onError) }
                },
            ) { Text("Change password") }

            HorizontalDivider(color = AppColors.border)
            Text("Delete account", style = AppType.section.copy(color = AppColors.error))
            Text("Deletes your account, your files, and the shared workspaces you are the only owner of.", style = AppType.small)
            PasswordField(deletePassword, "Password") { deletePassword = it }
            TextButton(enabled = deletePassword.isNotEmpty(), onClick = { confirmDelete = true }) { Text("Delete account", color = AppColors.error) }
        }
    }

    if (confirmLogoutAll) {
        ConfirmDialog(
            "Log out everywhere?", "You are logged out on all devices, including this one.", "Log out",
            onConfirm = { end(account::logoutAll) }, onDismiss = { confirmLogoutAll = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            "Delete account?", "Your account and all your todo files are deleted. This can't be undone.", "Delete",
            onConfirm = { end { onError -> account.deleteAccount(deletePassword, onError) } }, onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
