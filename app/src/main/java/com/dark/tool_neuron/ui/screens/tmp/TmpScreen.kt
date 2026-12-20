package com.dark.tool_neuron.ui.screens.tmp

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dark.tool_neuron.tmp.PinMode
import com.dark.tool_neuron.tmp.TmpPartition
import com.dark.tool_neuron.tmp.TmpUiState
import com.dark.tool_neuron.tmp.WriteMode
import com.dark.tool_neuron.ui.components.BodyLabel
import com.dark.tool_neuron.ui.components.CaptionText
import com.dark.tool_neuron.ui.icons.TnIcons
import com.dark.tool_neuron.viewmodel.TmpViewModel

@Composable
fun TmpScreen(innerPadding: PaddingValues, viewModel: TmpViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (!state.unlocked) {
            TmpUnlock(state = state, viewModel = viewModel)
        } else {
            TmpBrowser(state = state, viewModel = viewModel)
        }
    }
}

@Composable
private fun TmpUnlock(state: TmpUiState, viewModel: TmpViewModel) {
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(imageVector = TnIcons.Lock, contentDescription = null)
        Spacer(Modifier.height(12.dp))
        BodyLabel(text = "The Memory Path")
        CaptionText(text = "One password. Memory, Notes and Lore stay encrypted at rest.")
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        if (state.initialized) {
            Button(onClick = { viewModel.unlock(password); password = "" }) { Text("Unlock") }
        } else {
            Button(onClick = { viewModel.create(password); password = "" }) { Text("Create") }
        }
        state.message?.let {
            Spacer(Modifier.height(8.dp))
            CaptionText(text = it)
        }
    }
}

@Composable
private fun TmpBrowser(state: TmpUiState, viewModel: TmpViewModel) {
    val context = LocalContext.current
    val models by viewModel.models.collectAsStateWithLifecycle()
    var newName by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var copyPath by remember { mutableStateOf<String?>(null) }
    var showPersonaEditor by remember { mutableStateOf(false) }
    var personaDraft by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        CaptionText(
            text = "The full TMP is injected into the system prompt. Browse memory, notes, and lore below.",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TmpPartition.entries.forEach { partition ->
                FilterChip(
                    selected = state.partition == partition,
                    onClick = { viewModel.select(partition, state.modelId) },
                    label = { Text(partition.name.lowercase()) },
                )
            }
            if (state.partition != TmpPartition.MEMORY) {
                TextButton(onClick = { showModelPicker = true }) {
                    Text(state.modelId ?: "Select model")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CaptionText("Self (model-written, always on)")
                Text(
                    text = when {
                        state.modelId == null -> "Select a model to see its persona."
                        state.persona.isBlank() -> "No persona yet — the model can create one."
                        else -> state.persona
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.persona.isNotBlank()) {
                    CaptionText("~${(state.persona.length + 3) / 4} tokens · separate from the context window")
                }
            }
            TextButton(
                onClick = {
                    personaDraft = state.persona
                    showPersonaEditor = true
                },
                enabled = state.modelId != null,
            ) { Text("View/Edit") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                label = { Text("Search") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { viewModel.search(searchText) }) { Text("Find") }
        }

        if (state.searchResults.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptionText(
                    text = "${state.searchResults.size} result(s)",
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.clearSearch() }) { Text("Clear") }
            }
            state.searchResults.take(6).forEach { hit ->
                Text(
                    text = "${hit.path}:${hit.line} — ${hit.snippet}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.open(hit.path) }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        if (state.quota > 0) {
            val fraction = (state.usage.toFloat() / state.quota.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            CaptionText(
                text = "${state.usage} / ${state.quota} bytes",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.files, key = { it.path }) { entry ->
                ListItem(
                    headlineContent = { Text(entry.path.substringAfterLast('/')) },
                    supportingContent = {
                        Text(
                            "${entry.size} B · v${entry.version}" +
                                if (entry.pinned == PinMode.ALWAYS) " · pinned" else "",
                        )
                    },
                    trailingContent = {
                        Row {
                            TextButton(
                                onClick = {
                                    viewModel.pin(
                                        entry.path,
                                        if (entry.pinned == PinMode.ALWAYS) PinMode.INDEX else PinMode.ALWAYS,
                                    )
                                },
                            ) { Text(if (entry.pinned == PinMode.ALWAYS) "Unpin" else "Pin") }
                            if (state.partition != TmpPartition.MEMORY) {
                                TextButton(onClick = { copyPath = entry.path }) { Text("Copy") }
                            }
                            TextButton(onClick = { viewModel.trash(entry.path) }) { Text("Trash") }
                        }
                    },
                    modifier = Modifier.clickable { viewModel.open(entry.path) },
                )
            }
        }

        state.openPath?.let { path ->
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptionText(text = path, modifier = Modifier.weight(1f))
                TextButton(onClick = { viewModel.save() }) { Text("Save") }
                TextButton(onClick = { viewModel.save(WriteMode.APPEND) }) { Text("Append") }
                TextButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TITLE, path.substringAfterLast('/'))
                            putExtra(Intent.EXTRA_TEXT, state.openContent)
                        }
                        context.startActivity(Intent.createChooser(intent, "Export"))
                    },
                ) { Text("Export") }
            }
            OutlinedTextField(
                value = state.openContent,
                onValueChange = viewModel::edit,
                modifier = Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 16.dp),
            )
        }

        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("New file name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { viewModel.newFile(newName); newName = "" },
                enabled = newName.isNotBlank(),
            ) { Text("New") }
        }
    }

    if (showPersonaEditor) {
        AlertDialog(
            onDismissRequest = { showPersonaEditor = false },
            title = { Text("Self / persona") },
            text = {
                Column {
                    OutlinedTextField(
                        value = personaDraft,
                        onValueChange = { personaDraft = it },
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                    )
                    CaptionText(
                        "No size cap. The model rewrites this with tmp_self_update; " +
                            "every version stays in history.",
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.savePersona(personaDraft)
                        showPersonaEditor = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPersonaEditor = false }) { Text("Cancel") }
            },
        )
    }

    if (showModelPicker) {
        AlertDialog(
            onDismissRequest = { showModelPicker = false },
            title = { Text("Model") },
            text = {
                Column {
                    TextButton(
                        onClick = { viewModel.selectModel(null); showModelPicker = false },
                    ) { Text("None (shared)") }
                    models.forEach { model ->
                        TextButton(
                            onClick = { viewModel.selectModel(model.id); showModelPicker = false },
                        ) { Text("${model.name} (${model.id})") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelPicker = false }) { Text("Close") }
            },
        )
    }

    copyPath?.let { path ->
        AlertDialog(
            onDismissRequest = { copyPath = null },
            title = { Text("Copy to model") },
            text = {
                Column {
                    if (models.isEmpty()) {
                        Text("No installed models found.")
                    } else {
                        models.forEach { model ->
                            TextButton(
                                onClick = {
                                    viewModel.copyToModel(path, model.id)
                                    copyPath = null
                                },
                            ) { Text("${model.name} (${model.id})") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { copyPath = null }) { Text("Cancel") }
            },
        )
    }
}
