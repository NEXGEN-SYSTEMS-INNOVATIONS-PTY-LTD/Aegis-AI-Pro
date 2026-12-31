package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.StarterTemplate
import com.example.data.UiState
import com.example.data.WorkspaceFile
import com.example.data.WorkspaceTemplates
import com.example.engine.InlineAiAssistResult
import com.example.engine.RepoAnalyzer
import com.example.ui.components.GitHubRepoImportDialog
import com.example.ui.components.InlineAiPairArchitectDialog
import com.example.ui.components.NewWorkspaceFileDialog
import com.example.ui.components.WorkspaceCodeSearchDialog
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceIdeScreen(
    filesState: UiState<List<WorkspaceFile>>,
    codeSearchOutput: String?,
    githubImportBusy: Boolean,
    inlineAssistState: UiState<InlineAiAssistResult>?,
    onSaveFile: (path: String, content: String) -> Unit,
    onDeleteFile: (WorkspaceFile) -> Unit,
    onSeedTemplate: (StarterTemplate) -> Unit,
    onSearchCode: (pattern: String, glob: String) -> Unit,
    onClearSearch: () -> Unit,
    onImportGitHub: (repoSlug: String, subpath: String) -> Unit,
    onRunInlineAssist: (mode: String, file: WorkspaceFile, draft: String, instruction: String) -> Unit,
    onClearInlineAssist: () -> Unit
) {
    var selectedPath by rememberSaveable { mutableStateOf("") }
    var editorDraft by rememberSaveable { mutableStateOf("") }
    var showNewFileDialog by rememberSaveable { mutableStateOf(false) }
    var showSearchDialog by rememberSaveable { mutableStateOf(false) }
    var showGitHubImportDialog by rememberSaveable { mutableStateOf(false) }
    var showInlineAiDialog by rememberSaveable { mutableStateOf(false) }

    val files = (filesState as? UiState.Success)?.data.orEmpty()
    val activeFile = files.firstOrNull { it.path == selectedPath } ?: files.firstOrNull()

    LaunchedEffect(activeFile?.path, activeFile?.content) {
        if (activeFile != null) {
            selectedPath = activeFile.path
            editorDraft = activeFile.content
        }
    }

    if (showNewFileDialog) {
        BackHandler { showNewFileDialog = false }
        NewWorkspaceFileDialog(
            onDismiss = { showNewFileDialog = false },
            onCreate = { newPath, initialContent ->
                showNewFileDialog = false
                selectedPath = newPath
                editorDraft = initialContent
                onSaveFile(newPath, initialContent)
            }
        )
    }

    if (showSearchDialog) {
        BackHandler { showSearchDialog = false }
        WorkspaceCodeSearchDialog(
            searchOutput = codeSearchOutput,
            onSearch = onSearchCode,
            onDismiss = {
                onClearSearch()
                showSearchDialog = false
            }
        )
    }

    if (showGitHubImportDialog) {
        BackHandler(enabled = !githubImportBusy) { showGitHubImportDialog = false }
        GitHubRepoImportDialog(
            isImporting = githubImportBusy,
            onImport = { repo, subpath ->
                onImportGitHub(repo, subpath)
            },
            onDismiss = { showGitHubImportDialog = false }
        )
    }

    if (showInlineAiDialog && activeFile != null) {
        BackHandler {
            onClearInlineAssist()
            showInlineAiDialog = false
        }
        InlineAiPairArchitectDialog(
            activeFile = activeFile,
            currentDraft = editorDraft,
            existingFiles = files,
            assistState = inlineAssistState,
            onRunAssist = { mode, instruction ->
                onRunInlineAssist(mode, activeFile, editorDraft, instruction)
            },
            onApplyProposal = { targetPath, newContent ->
                selectedPath = targetPath
                editorDraft = newContent
                onSaveFile(targetPath, newContent)
                onClearInlineAssist()
                showInlineAiDialog = false
            },
            onDismiss = {
                onClearInlineAssist()
                showInlineAiDialog = false
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("workspace_ide_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Action Toolbar
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(id = R.string.workspace_title),
                    style = MaterialTheme.typography.titleLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showSearchDialog = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("workspace_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(id = R.string.workspace_search_code))
                    }
                    OutlinedButton(
                        onClick = { showGitHubImportDialog = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("workspace_import_github_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(id = R.string.workspace_import_github))
                    }
                    Button(
                        onClick = { showNewFileDialog = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("workspace_new_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(id = R.string.workspace_new_file))
                    }
                }
            }
        }

        when (filesState) {
            is UiState.Loading -> {
                item { CircularProgressIndicator(modifier = Modifier.padding(24.dp)) }
            }
            is UiState.Error -> {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            text = filesState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            is UiState.Success -> {
                if (files.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.img_workspace_blueprint_1797603083681),
                                    contentDescription = stringResource(id = R.string.workspace_blueprint_desc),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(170.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                )
                                Text(
                                    text = stringResource(id = R.string.workspace_empty_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(id = R.string.workspace_empty_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    // File Explorer Strip
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(files, key = { it.id }) { file ->
                                FilterChip(
                                    selected = activeFile?.id == file.id,
                                    onClick = {
                                        selectedPath = file.path
                                        editorDraft = file.content
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (file.diagnosticCount > 0) {
                                                Icons.Default.Warning
                                            } else {
                                                Icons.Default.CheckCircle
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (file.diagnosticCount > 0) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.tertiary
                                            }
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = file.path,
                                            fontFamily = JetBrainsMonoFontFamily
                                        )
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("file_tab_${file.id}")
                                )
                            }
                        }
                    }

                    // Active Monospace Code Editor + AST Outline + Inline AI Pair-Architect
                    if (activeFile != null) {
                        item {
                            val symbolOutline = remember(activeFile.language, editorDraft) {
                                RepoAnalyzer.extractSymbolOutline(activeFile.language, editorDraft)
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = activeFile.path,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontFamily = JetBrainsMonoFontFamily
                                            )
                                            Text(
                                                text = "Language: ${activeFile.language.uppercase()} • ${editorDraft.lines().size} lines • ${symbolOutline.size} AST symbol(s)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteFile(activeFile) },
                                            modifier = Modifier.testTag("delete_file_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Delete file ${activeFile.path}"
                                            )
                                        }
                                    }

                                    // AST Symbol Outline Bar
                                    if (symbolOutline.isNotEmpty()) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(
                                                symbolOutline,
                                                key = { (ln, sym) -> "$ln-$sym" }
                                            ) { (lineNum, symbolLabel) ->
                                                AssistChip(
                                                    onClick = {},
                                                    enabled = false,
                                                    label = {
                                                        Text(
                                                            text = "L$lineNum: ${symbolLabel.trim().take(34)}",
                                                            fontFamily = JetBrainsMonoFontFamily,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    // Static Diagnostics Status Banner
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (activeFile.diagnosticCount > 0) {
                                                MaterialTheme.colorScheme.errorContainer
                                            } else {
                                                MaterialTheme.colorScheme.tertiaryContainer
                                            }
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "STATIC DIAGNOSTICS: ${activeFile.diagnosticsReport}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }

                                    OutlinedTextField(
                                        value = editorDraft,
                                        onValueChange = { editorDraft = it },
                                        textStyle = TextStyle(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp
                                        ),
                                        minLines = 12,
                                        maxLines = 22,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("code_editor_input")
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { showInlineAiDialog = true },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("open_inline_ai_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoFixHigh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(id = R.string.workspace_ai_assist))
                                        }

                                        Button(
                                            onClick = { onSaveFile(activeFile.path, editorDraft) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("save_file_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Save,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(id = R.string.workspace_save_file))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Starter Repository Template Cards
                item {
                    Text(
                        text = "STARTER REPOSITORY TEMPLATES",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(WorkspaceTemplates.all, key = { it.key }) { template ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = template.title,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = template.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = { onSeedTemplate(template) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("seed_template_${template.key}")
                            ) {
                                Text("Load ${template.files.size} Files into Workspace")
                            }
                        }
                    }
                }
            }
        }
    }
}
