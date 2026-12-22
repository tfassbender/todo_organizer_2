package com.tfassbender.todo.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.BuildConfig
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.domain.OpenMode
import com.tfassbender.todo.ui.SessionViewModel
import com.tfassbender.todo.ui.setup.Message
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

private const val AUTHOR = "Tobias Faßbender"
private const val PROJECT_URL = "https://github.com/tfassbender/todo_organizer_2"

/**
 * In which view files open, the server, the user's account ([user] is null in auth mode "none") and the versions. What ends the session or leaves
 * the server runs through [leaving], which saves the open file first.
 */
@Composable
fun SettingsPage(
    account: SessionViewModel,
    user: User?,
    serverUrl: String,
    serverVersion: String?,
    leaving: (action: () -> Unit) -> Unit,
    openMode: OpenMode,
    onOpenMode: (OpenMode) -> Unit,
    onNameChanged: () -> Unit,
    onBack: () -> Unit,
) {
    var name by remember(user?.displayName) { mutableStateOf(user?.displayName.orEmpty()) }
    var changingName by remember { mutableStateOf(false) }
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

    Page("Settings", onBack) {
        // stays visible above the scrolling part
        Column(Modifier.padding(horizontal = 20.dp)) { Message(error, AppColors.error) }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("View of an opened file", style = AppType.headline)
            Column(Modifier.selectableGroup()) {
                for (mode in OpenMode.entries) {
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = mode == openMode, role = Role.RadioButton, onClick = { onOpenMode(mode) }).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = mode == openMode, onClick = null)
                        Text(mode.label, style = AppType.body)
                    }
                }
            }
            HorizontalDivider(color = AppColors.border)

            if (user != null) {
                Text("Account", style = AppType.headline)
                Text(user.email, style = AppType.small)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(
                        enabled = !changingName && name.isNotBlank() && name.trim() != user.displayName,
                        onClick = {
                            changingName = true
                            error = null
                            account.changeName(name) {
                                changingName = false
                                error = it
                                if (it == null) onNameChanged()
                            }
                        },
                    ) { Text("Save") }
                }
                Text("People you share workspaces with see this name.", style = AppType.small)
                Button(onClick = { leaving(account::logout) }, modifier = Modifier.fillMaxWidth()) { Text("Log out") }
                PageButton("Log out on all devices", onClick = { confirmLogoutAll = true })
                HorizontalDivider(color = AppColors.border)
            }

            Text("Server", style = AppType.headline)
            Text(serverUrl, style = AppType.small)
            PageButton("Change server", onClick = { leaving(account::changeServer) })

            if (user != null) {
                HorizontalDivider(color = AppColors.border)
                Text("Change password", style = AppType.headline)
                Text("You have to log in again on all devices afterwards.", style = AppType.small)
                PasswordField(currentPassword, "Current password") { currentPassword = it }
                PasswordField(newPassword, "New password") { newPassword = it }
                PasswordField(repeated, "Repeat the new password") { repeated = it }
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = currentPassword.isNotEmpty() && newPassword.isNotEmpty() && repeated.isNotEmpty(),
                    onClick = {
                        if (newPassword != repeated) error = "The new passwords don't match."
                        else end { onError -> account.changePassword(currentPassword, newPassword, onError) }
                    },
                ) { Text("Change password") }

                HorizontalDivider(color = AppColors.border)
                Text("Delete account", style = AppType.headline.copy(color = AppColors.error))
                Text("Deletes your account, your files, and the shared workspaces you are the only owner of.", style = AppType.small)
                PasswordField(deletePassword, "Password") { deletePassword = it }
                PageButton("Delete my account", enabled = deletePassword.isNotEmpty(), danger = true, onClick = { confirmDelete = true })
            }

            HorizontalDivider(color = AppColors.border)
            Text("About", style = AppType.headline)
            Text(
                "App ${BuildConfig.VERSION_NAME}" + serverVersion?.let { " · Server $it" }.orEmpty() + "\nby $AUTHOR",
                style = AppType.small,
            )
            val uriHandler = LocalUriHandler.current
            PageButton("Open the project on GitHub", onClick = { uriHandler.openUri(PROJECT_URL) })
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
