package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.EngineeringMemory
import com.example.data.UiState
import com.example.ui.theme.JetBrainsMonoFontFamily

private val MEMORY_CATEGORIES = listOf(
    "all",
    "architecture",
    "root_cause",
    "invariant",
    "convention",
    "skill"
)

@Composable
fun MemorySkillsScreen(
    memoriesState: UiState<List<EngineeringMemory>>,
    searchQuery: String,
    selectedCategory: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onSaveMemory: (id: String?, category: String, title: String, content: String, relatedFiles: String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onBootstrapSkills: () -> Unit,
    onImportKnowledge: (repo: String, subpath: String) -> Unit,
    knowledgeImportBusy: Boolean
) {
    var editingMemory by rememberSaveable { mutableStateOf<String?>(null) }
    var showEditorDialog by rememberSaveable { mutableStateOf(false) }
    var knowledgeRepo by rememberSaveable { mutableStateOf("") }
    var knowledgeSubpath by rememberSaveable { mutableStateOf("") }

    val memories = (memoriesState as? UiState.Success)?.data.orEmpty()
    val currentEditTarget = memories.firstOrNull { it.id == editingMemory }

    if (showEditorDialog) {
        BackHandler { showEditorDialog = false }
        MemoryEditorDialog(
            initial = currentEditTarget,
            onDismiss = {
                showEditorDialog = false
                editingMemory = null
            },
            onSave = { id, category, title, content, relatedFiles ->
                showEditorDialog = false
                editingMemory = null
                onSaveMemory(id, category, title, content, relatedFiles)
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("memory_skills_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(id = R.string.memory_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        editingMemory = null
                        showEditorDialog = true
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_memory_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(id = R.string.memory_add_button))
                }
            }
        }

        // Full-text Search + Default Skills Bootstrap
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Search, contentDescription = null)
                    },
                    placeholder = {
                        Text(stringResource(id = R.string.memory_search_placeholder))
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onBootstrapSkills,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("bootstrap_skills_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(id = R.string.memory_seed_skills))
                    }
                }

                OutlinedTextField(
                    value = knowledgeRepo,
                    onValueChange = { knowledgeRepo = it },
                    label = { Text("GitHub knowledge repository (owner/repo)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("knowledge_github_repo_input")
                )
                OutlinedTextField(
                    value = knowledgeSubpath,
                    onValueChange = { knowledgeSubpath = it },
                    label = { Text("Optional folder filter (e.g. .aegis/skills)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("knowledge_github_path_input")
                )
                OutlinedButton(
                    onClick = { onImportKnowledge(knowledgeRepo, knowledgeSubpath) },
                    enabled = !knowledgeImportBusy && knowledgeRepo.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("import_github_knowledge_button")
                ) {
                    if (knowledgeImportBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Import Markdown knowledge & playbooks")
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(MEMORY_CATEGORIES, key = { it }) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { onSelectCategory(cat) },
                            label = { Text(cat.uppercase()) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("memory_cat_chip_$cat")
                        )
                    }
                }
            }
        }

        when (memoriesState) {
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
                            text = memoriesState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            is UiState.Success -> {
                if (memories.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Text(
                                text = "No matching ADRs, postmortems, or `.aegis/skills/*.md` playbooks found. Tap 'Bootstrap Default Skills' or 'Record Memory' to seed cross-run knowledge.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(memories, key = { it.id }) { mem ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("memory_card_${mem.id}"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "[${mem.category.uppercase()}]",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (mem.category == "skill") {
                                                MaterialTheme.colorScheme.secondary
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            }
                                        )
                                        Text(
                                            text = mem.title,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }
                                    Row {
                                        IconButton(
                                            onClick = {
                                                editingMemory = mem.id
                                                showEditorDialog = true
                                            },
                                            modifier = Modifier.testTag("edit_memory_${mem.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "Edit ${mem.title}"
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteMemory(mem.id) },
                                            modifier = Modifier.testTag("delete_memory_${mem.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Delete ${mem.title}"
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = mem.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                if (mem.relatedFiles.isNotBlank()) {
                                    Text(
                                        text = "Scope: ${mem.relatedFiles}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryEditorDialog(
    initial: EngineeringMemory?,
    onDismiss: () -> Unit,
    onSave: (id: String?, category: String, title: String, content: String, relatedFiles: String) -> Unit
) {
    var category by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.category ?: "architecture")
    }
    var title by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.title.orEmpty())
    }
    var content by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.content.orEmpty())
    }
    var relatedFiles by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.relatedFiles.orEmpty())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Record Engineering Memory" else "Edit Memory / Skill") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MEMORY_CATEGORIES.filter { it != "all" }.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.uppercase()) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title / Skill Identifier") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_title_input")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Invariant, Root-Cause ADR, or Playbook Steps") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_content_input")
                )
                OutlinedTextField(
                    value = relatedFiles,
                    onValueChange = { relatedFiles = it },
                    label = { Text("Related Files (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(initial?.id, category, title, content, relatedFiles) },
                enabled = title.isNotBlank() && content.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_save_memory_button")
            ) {
                Text("Save")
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
