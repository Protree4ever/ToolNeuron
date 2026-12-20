package com.dark.tool_neuron.ui.screens.tmp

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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    var newName by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TmpPartition.entries.forEach { partition ->
                FilterChip(
                    selected = state.partition == partition,
                    onClick = { viewModel.select(partition, state.modelId) },
                    label = { Text(partition.name.lowercase()) },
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
}
