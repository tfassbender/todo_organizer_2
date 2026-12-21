package com.tfassbender.todo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tfassbender.todo.AppContainer
import com.tfassbender.todo.ui.main.MainScreen
import com.tfassbender.todo.ui.setup.LoadingScreen
import com.tfassbender.todo.ui.setup.LoginScreen
import com.tfassbender.todo.ui.setup.OfflineScreen
import com.tfassbender.todo.ui.setup.SetupScreen
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.TodoTheme

@Composable
fun AppRoot(container: AppContainer) {
    val session: SessionViewModel = viewModel(factory = SessionViewModel.factory(container))
    TodoTheme {
        Box(Modifier.fillMaxSize().background(AppColors.bg)) {
            when (val state = session.state) {
                SessionState.Starting -> LoadingScreen()
                is SessionState.Setup -> SetupScreen(state, session::connect)
                is SessionState.Offline -> OfflineScreen(state, session::retry, session::changeServer)
                is SessionState.Login -> LoginScreen(state, session::login, session::changeServer)
                is SessionState.Ready -> MainScreen(
                    container = container,
                    session = state,
                    onLogout = session::logout,
                    onChangeServer = session::changeServer,
                    onSessionExpired = session::sessionExpired,
                )
            }
        }
    }
}
