package com.tfassbender.todo.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.R
import com.tfassbender.todo.domain.SearchHit
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/** Text search over the visible files of all workspaces. A tap opens the file at the line. */
@Composable
fun SearchPage(vm: TodoViewModel, onOpen: (SearchResult) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query, vm.workspaces) { vm.search(query) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focus.requestFocus()
        vm.reload() // changes made on other devices
    }

    Page("Search", onBack) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text("Search in all files") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_x), contentDescription = "Clear") }
            },
        )
        if (query.isNotBlank()) {
            Text(
                if (results.isEmpty()) "No matches found." else plural(results.size, "matching line"),
                style = AppType.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(results) { result ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(result) }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    val file = if (result.workspace.personal) result.filename else "${result.workspace.name} / ${result.filename}"
                    Text("$file · line ${result.hit.lineIndex + 1}", style = AppType.subtitle)
                    Text(highlighted(result.hit), style = AppType.body, maxLines = 4)
                }
                HorizontalDivider(color = AppColors.border.copy(alpha = 0.5f))
            }
        }
    }
}

private fun highlighted(hit: SearchHit) = buildAnnotatedString {
    append(hit.text)
    for (match in hit.matches) {
        addStyle(SpanStyle(background = AppColors.accent.copy(alpha = 0.35f), fontWeight = FontWeight.Bold), match.first, match.last + 1)
    }
}
