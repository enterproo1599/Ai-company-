package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.models.AppLanguage
import com.example.ui.theme.AppStrings
import com.example.ui.theme.LocalSemanticColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmployeeDmScreen(
    strings: AppStrings,
    language: AppLanguage,
    uiState: EmployeeDmUiState,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var promptText by rememberSaveable { mutableStateOf("") }
    val emp = uiState.employee
    val semantic = LocalSemanticColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_employee_dm")
    ) {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (emp != null) {
                        SpecialistAvatar(
                            name = emp.name,
                            avatarSeed = emp.avatarSeed,
                            status = emp.status,
                            size = 34.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Column {
                        Text(
                            text = emp?.let { if (language == AppLanguage.AR) it.nameAr else it.name } ?: strings.dmChatBtn,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = buildString {
                                append(uiState.activeModelId.ifBlank { "No model" })
                                if (uiState.fallbackActivated) append(" (Fallback)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.fallbackActivated) semantic.warning else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("dm_back_btn")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = strings.closeBtn)
                }
            },
            actions = {
                IconButton(onClick = onClearHistory, modifier = Modifier.testTag("dm_clear_btn")) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = strings.playgroundClearBtn)
                }
            }
        )

        // Live token & cost status strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = emp?.let { if (language == AppLanguage.AR) it.titleAr else it.title }.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val estSuffix = if (uiState.lastUsageEstimated) " (${strings.estimatedTag})" else ""
                Text(
                    text = "In: ${uiState.lastInTokens} | Out: ${uiState.lastOutTokens} | $" +
                        String.format(Locale.US, "%.5f", uiState.lastCostUsd) + estSuffix,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        uiState.errorMessage?.let { err ->
            Surface(
                color = semantic.danger.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dm_error_banner")
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.danger,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { Spacer(modifier = Modifier.height(6.dp)) }

            if (uiState.messages.isEmpty() && uiState.streamingBuffer.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp)
                    ) {
                        Text(
                            text = strings.dmEmptyHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                }
            }

            items(uiState.messages, key = { it.id }) { msg ->
                val isChairman = msg.authorId == "chairman"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isChairman) Arrangement.End else Arrangement.Start
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isChairman) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier.widthIn(max = 520.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = if (isChairman) strings.chairmanRole else emp?.name ?: msg.authorId,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = msg.content, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            if (uiState.streamingBuffer.isNotEmpty() || uiState.isStreaming) {
                item(key = "dm_streaming") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.widthIn(max = 520.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "${emp?.name ?: "Specialist"} • streaming...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = uiState.streamingBuffer.ifEmpty { "..." },
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(6.dp)) }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = { Text(strings.dmInputHint) },
                    maxLines = 4,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("dm_prompt_input")
                )

                if (uiState.isStreaming) {
                    Button(
                        onClick = onStopStreaming,
                        colors = ButtonDefaults.buttonColors(containerColor = semantic.danger),
                        modifier = Modifier.testTag("dm_stop_btn")
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = strings.playgroundStopBtn)
                    }
                } else {
                    Button(
                        enabled = promptText.isNotBlank(),
                        onClick = {
                            val toSend = promptText
                            promptText = ""
                            onSendMessage(toSend)
                        },
                        modifier = Modifier.testTag("dm_send_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = strings.playgroundSendBtn)
                    }
                }
            }
        }
    }
}
