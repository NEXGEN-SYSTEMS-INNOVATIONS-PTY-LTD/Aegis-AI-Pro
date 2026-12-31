package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.UiState
import com.example.data.WorkspaceFile
import com.example.engine.InlineAiAssistResult
import com.example.engine.RepoAnalyzer
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun NewWorkspaceFileDialog(
    onDismiss: () -> Unit,
    onCreate: (path: String, content: String) -> Unit
) {
    var path by rememberSaveable { mutableStateOf("src/module.py") }
    var content by rememberSaveable { mutableStateOf("def run() -> bool:\n    return True\n") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(id = R.string.workspace_new_file)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Relative File Path") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_file_path_input")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Initial Source Code") },
                    minLines = 5,
                    maxLines = 9,
                    textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_file_content_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(path, content) },
                enabled = path.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_new_file_button")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun WorkspaceCodeSearchDialog(
    searchOutput: String?,
    onSearch: (pattern: String, glob: String) -> Unit,
    onDismiss: () -> Unit
) {
    var pattern by rememberSaveable { mutableStateOf("") }
    var glob by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Regex & Glob Code Search") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text("Regex or Symbol Pattern") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_pattern_input")
                )
                OutlinedTextField(
                    value = glob,
                    onValueChange = { glob = it },
                    label = { Text("Optional File Glob (e.g. *.py)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (searchOutput != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = searchOutput,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSearch(pattern, glob) },
                enabled = pattern.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("execute_search_button")
            ) {
                Text("Search")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitHubRepoImportDialog(
    isImporting: Boolean,
    onImport: (repoSlug: String, subpath: String) -> Unit,
    onDismiss: () -> Unit
) {
    var repoInput by rememberSaveable { mutableStateOf("pallets/itsdangerous") }
    var subpathInput by rememberSaveable { mutableStateOf("src") }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text("Import GitHub Repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Fetch real source files (.py, .ts, .kt, .rs, .go, .json, .toml) via GitHub REST API directly into your Cloud Firestore workspace.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("pallets/itsdangerous", "keleshev/schema").forEach { sample ->
                        AssistChip(
                            onClick = {
                                repoInput = sample
                                subpathInput = ""
                            },
                            label = { Text(sample, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it },
                    label = { Text("Repository (owner/repo or URL)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_import_repo_input")
                )
                OutlinedTextField(
                    value = subpathInput,
                    onValueChange = { subpathInput = it },
                    label = { Text("Optional Subdirectory Filter (e.g. src/)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_import_subpath_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(repoInput, subpathInput) },
                enabled = !isImporting && repoInput.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_github_import_button")
            ) {
                if (isImporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Importing…")
                } else {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isImporting,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineAiPairArchitectDialog(
    activeFile: WorkspaceFile,
    currentDraft: String,
    existingFiles: List<WorkspaceFile>,
    assistState: UiState<InlineAiAssistResult>?,
    onRunAssist: (mode: String, instruction: String) -> Unit,
    onApplyProposal: (targetPath: String, newContent: String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedMode by rememberSaveable { mutableStateOf("custom_refactor") }
    var customInstruction by rememberSaveable {
        mutableStateOf("Harden input validation, add strict types, and eliminate edge-case bugs.")
    }

    val modes = listOf(
        "custom_refactor" to "Refactor",
        "fix_diagnostics" to "Auto-Fix Lint",
        "generate_tests" to "Gen Unit Tests",
        "explain" to "Explain & Audit"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aegis Inline Pair-Architect") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Target: ${activeFile.path}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.primary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    modes.forEach { (key, label) ->
                        FilterChip(
                            selected = selectedMode == key,
                            onClick = { selectedMode = key },
                            label = { Text(label) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("inline_ai_mode_$key")
                        )
                    }
                }

                if (selectedMode == "custom_refactor") {
                    OutlinedTextField(
                        value = customInstruction,
                        onValueChange = { customInstruction = it },
                        label = { Text("Surgical Refactoring Directive") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inline_ai_prompt_input")
                    )
                }

                Button(
                    onClick = { onRunAssist(selectedMode, customInstruction) },
                    enabled = assistState !is UiState.Loading &&
                        (selectedMode != "custom_refactor" || customInstruction.isNotBlank()),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("run_inline_ai_button")
                ) {
                    if (assistState is UiState.Loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Synthesizing with Gemini 4 Hydrogen…")
                    } else {
                        Icon(
                            imageVector = Icons.Default.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run AI Action")
                    }
                }

                when (assistState) {
                    is UiState.Error -> {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Text(
                                text = assistState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    is UiState.Success -> {
                        val res = assistState.data
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "MODEL: ${res.modelUsed} -> `${res.targetPath}`",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = res.explanation,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                res.keyChanges.forEach { bullet ->
                                    Text(
                                        text = "• $bullet",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (res.proposedContent.isNotBlank()) {
                                    val beforeContent = remember(res.targetPath, currentDraft, existingFiles) {
                                        if (res.targetPath == activeFile.path) {
                                            mapOf(res.targetPath to currentDraft)
                                        } else {
                                            val existingTarget = existingFiles.firstOrNull { it.path == res.targetPath }
                                            if (existingTarget != null) mapOf(res.targetPath to existingTarget.content)
                                            else emptyMap()
                                        }
                                    }
                                    val previewDiff = remember(beforeContent, res.targetPath, res.proposedContent) {
                                        RepoAnalyzer.computeUnifiedDiff(
                                            beforeMap = beforeContent,
                                            afterMap = mapOf(res.targetPath to res.proposedContent)
                                        )
                                    }

                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.background,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(8.dp)
                                        ) {
                                            previewDiff.lines().take(65).forEach { line ->
                                                val lineColor = when {
                                                    line.startsWith("+") && !line.startsWith("+++") ->
                                                        MaterialTheme.colorScheme.tertiary
                                                    line.startsWith("-") && !line.startsWith("---") ->
                                                        MaterialTheme.colorScheme.error
                                                    line.startsWith("@@") ->
                                                        MaterialTheme.colorScheme.secondary
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                }
                                                Text(
                                                    text = line,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    color = lineColor
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {}
                }
            }
        },
        confirmButton = {
            val proposal = (assistState as? UiState.Success)?.data
            if (proposal != null && proposal.proposedContent.isNotBlank()) {
                Button(
                    onClick = {
                        onApplyProposal(proposal.targetPath, proposal.proposedContent)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("apply_inline_ai_diff_button")
                ) {
                    Text(stringResource(id = R.string.workspace_apply_patch))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}
