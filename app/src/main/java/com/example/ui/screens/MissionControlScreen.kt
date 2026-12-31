package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.EngineeringRun
import com.example.data.RunEvent
import com.example.data.RunTask
import com.example.data.UiState
import com.example.data.WorkspaceTemplates
import com.example.ui.components.DagGraphCanvasSection
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MissionControlScreen(
    runsState: UiState<List<EngineeringRun>>,
    selectedRunId: String,
    activeExecutingRunId: String?,
    tasksState: UiState<List<RunTask>>,
    eventsState: UiState<List<RunEvent>>,
    repoAstMap: String,
    onSelectRun: (String) -> Unit,
    onLaunchRun: (goal: String, effort: String, parallel: Boolean, review: Boolean) -> Unit,
    onResumeRun: (EngineeringRun) -> Unit,
    onSteerRun: (String) -> Unit,
    onCancelRun: (EngineeringRun?) -> Unit,
    onDeleteRun: (String) -> Unit
) {
    var goalInput by rememberSaveable {
        mutableStateOf(WorkspaceTemplates.all.first().suggestedGoal)
    }
    var effortTier by rememberSaveable { mutableStateOf("high") }
    var parallelWorktrees by rememberSaveable { mutableStateOf(true) }
    var adversarialReview by rememberSaveable { mutableStateOf(true) }
    var steeringInput by rememberSaveable { mutableStateOf("") }
    var consoleTabIndex by rememberSaveable { mutableIntStateOf(0) }

    val runs = (runsState as? UiState.Success)?.data.orEmpty()
    val currentRun = runs.firstOrNull { it.id == selectedRunId } ?: runs.firstOrNull()
    val isCurrentRunExecuting = currentRun != null && activeExecutingRunId == currentRun.id

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("mission_control_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Objective Launcher Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(id = R.string.mission_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "GEMINI-4-HYDROGEN",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    // Quick Preset Engineering Goals
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(WorkspaceTemplates.all, key = { it.key }) { tpl ->
                            AssistChip(
                                onClick = { goalInput = tpl.suggestedGoal },
                                label = {
                                    Text(
                                        text = tpl.title,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("preset_goal_${tpl.key}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = { goalInput = it },
                        placeholder = {
                            Text(text = stringResource(id = R.string.mission_goal_placeholder))
                        },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mission_goal_input")
                    )

                    // Effort Tier + Parallel Worktrees + Adversarial Review Toggles
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("low", "medium", "high", "max").forEach { tier ->
                            FilterChip(
                                selected = effortTier == tier,
                                onClick = { effortTier = tier },
                                label = { Text("Effort: ${tier.uppercase()}") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("effort_chip_$tier")
                            )
                        }
                        FilterChip(
                            selected = parallelWorktrees,
                            onClick = { parallelWorktrees = !parallelWorktrees },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.AccountTree,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Parallel Worktrees") },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_parallel_worktrees")
                        )
                        FilterChip(
                            selected = adversarialReview,
                            onClick = { adversarialReview = !adversarialReview },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Security,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Adversarial Review") },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_adversarial_review")
                        )
                    }

                    Button(
                        onClick = {
                            onLaunchRun(goalInput, effortTier, parallelWorktrees, adversarialReview)
                        },
                        enabled = activeExecutingRunId == null && goalInput.trim().length >= 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("launch_agent_button")
                    ) {
                        if (activeExecutingRunId != null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Autonomous Run Executing…")
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(id = R.string.mission_launch_button))
                        }
                    }
                }
            }
        }

        // 2. Run Selector & Live HITL Steering Bar
        if (runsState is UiState.Error) {
            item {
                ErrorCard(message = runsState.message)
            }
        } else if (runs.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        text = stringResource(id = R.string.mission_empty_runs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(runs, key = { it.id }) { run ->
                        val isSelected = currentRun?.id == run.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectRun(run.id) },
                            label = {
                                Text(
                                    text = "${run.status.uppercase()} • ${run.goal.take(28)}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("run_selector_chip_${run.id}")
                        )
                    }
                }
            }

            if (currentRun != null) {
                // Active Run Summary & HITL Controls
                item {
                    RunStatusAndSteeringCard(
                        run = currentRun,
                        isExecuting = isCurrentRunExecuting,
                        anyExecuting = activeExecutingRunId != null,
                        steeringInput = steeringInput,
                        onSteeringChange = { steeringInput = it },
                        onSendSteering = {
                            onSteerRun(steeringInput)
                            steeringInput = ""
                        },
                        onResume = { onResumeRun(currentRun) },
                        onCancel = { onCancelRun(currentRun) },
                        onDelete = { onDeleteRun(currentRun.id) }
                    )
                }

                // 3. Interactive Topological DAG Canvas Graph
                item {
                    val tasks = (tasksState as? UiState.Success)?.data.orEmpty()
                    if (tasks.isNotEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "TOPOLOGICAL DAG WORKTREE GRAPH (${tasks.count { it.status == "completed" }}/${tasks.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                DagGraphCanvasSection(tasks = tasks)
                            }
                        }
                    }
                }

                // 4. Tabbed Console: Stream | Git Diff | Report | AST Map
                item {
                    val context = LocalContext.current
                    val tabTitles = listOf(
                        stringResource(id = R.string.mission_tab_stream),
                        stringResource(id = R.string.mission_tab_diff),
                        stringResource(id = R.string.mission_tab_report),
                        stringResource(id = R.string.mission_tab_repo)
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            PrimaryScrollableTabRow(
                                selectedTabIndex = consoleTabIndex,
                                edgePadding = 8.dp,
                                containerColor = MaterialTheme.colorScheme.surface
                            ) {
                                tabTitles.forEachIndexed { idx, title ->
                                    Tab(
                                        selected = consoleTabIndex == idx,
                                        onClick = { consoleTabIndex = idx },
                                        text = { Text(title) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("console_tab_$idx")
                                    )
                                }
                            }

                            when (consoleTabIndex) {
                                0 -> EventStreamPanel(eventsState = eventsState)
                                1 -> {
                                    if (currentRun.unifiedDiff.isNotBlank()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    copyTextToClipboard(
                                                        context = context,
                                                        label = "Aegis Git Diff",
                                                        text = currentRun.unifiedDiff
                                                    )
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("copy_git_diff_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(id = R.string.mission_copy_diff))
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    sharePlainText(
                                                        context = context,
                                                        subject = "Aegis Patch (${currentRun.id})",
                                                        body = currentRun.unifiedDiff
                                                    )
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("share_git_patch_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Share,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(id = R.string.mission_share_patch))
                                            }
                                        }
                                    }
                                    MonospaceBlockPanel(
                                        content = currentRun.unifiedDiff.ifBlank {
                                            "No unified git diff hunks generated yet."
                                        },
                                        highlightDiff = true
                                    )
                                }
                                2 -> {
                                    val reportText = currentRun.auditReport.ifBlank { currentRun.reviewSummary }
                                    if (reportText.isNotBlank()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    sharePlainText(
                                                        context = context,
                                                        subject = "Aegis Delivery Report (${currentRun.id})",
                                                        body = reportText
                                                    )
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("share_audit_report_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Share,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(id = R.string.mission_share_report))
                                            }
                                        }
                                    }
                                    MonospaceBlockPanel(
                                        content = reportText.ifBlank {
                                            "Delivery audit report will populate once DAG verification finishes."
                                        },
                                        highlightDiff = false
                                    )
                                }
                                3 -> MonospaceBlockPanel(
                                    content = repoAstMap,
                                    highlightDiff = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunStatusAndSteeringCard(
    run: EngineeringRun,
    isExecuting: Boolean,
    anyExecuting: Boolean,
    steeringInput: String,
    onSteeringChange: (String) -> Unit,
    onSendSteering: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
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
                        text = "STATUS: ${run.status.uppercase()} • VERDICT: ${run.reviewVerdict.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = run.goal,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!isExecuting) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_run_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete engineering run",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (isExecuting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Text(
                text = "Tokens: ${run.inputTokens} in / ${run.outputTokens} out • Review rounds: ${run.reviewRounds}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isExecuting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = steeringInput,
                        onValueChange = onSteeringChange,
                        placeholder = {
                            Text(stringResource(id = R.string.mission_steer_placeholder))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hitl_steer_input")
                    )
                    IconButton(
                        onClick = onSendSteering,
                        enabled = steeringInput.isNotBlank(),
                        modifier = Modifier.testTag("hitl_steer_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(id = R.string.mission_steer_button),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                OutlinedButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("cancel_run_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(id = R.string.mission_cancel_button))
                }
            } else if (run.status != "completed" && !anyExecuting) {
                Button(
                    onClick = onResume,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("resume_run_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(id = R.string.mission_resume_button))
                }
            }
        }
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun sharePlainText(context: Context, subject: String, body: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    val chooser = Intent.createChooser(sendIntent, subject).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }
}

@Composable
private fun EventStreamPanel(eventsState: UiState<List<RunEvent>>) {
    when (eventsState) {
        is UiState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
        is UiState.Error -> ErrorCard(message = eventsState.message)
        is UiState.Success -> {
            val events = eventsState.data
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (events.isEmpty()) {
                    Text(
                        text = "Waiting for initial telemetry events…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    events.forEach { evt ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (evt.errorFlag) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (evt.errorFlag) {
                                            Icons.Default.ErrorOutline
                                        } else {
                                            Icons.Default.CheckCircle
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = if (evt.errorFlag) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        }
                                    )
                                    Text(
                                        text = "#${evt.sequence} [${evt.eventType.uppercase()}] ${evt.taskKey}",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Text(
                                    text = evt.title,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                if (evt.detail.isNotBlank()) {
                                    Text(
                                        text = evt.detail,
                                        style = MaterialTheme.typography.bodySmall,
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

@Composable
private fun MonospaceBlockPanel(content: String, highlightDiff: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (!highlightDiff) {
            Text(
                text = content,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = JetBrainsMonoFontFamily,
                color = MaterialTheme.colorScheme.onSurface
            )
        } else {
            content.lines().forEach { line ->
                val color = when {
                    line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff --git") ->
                        MaterialTheme.colorScheme.primary
                    line.startsWith("@@") -> MaterialTheme.colorScheme.secondary
                    line.startsWith("+") -> MaterialTheme.colorScheme.tertiary
                    line.startsWith("-") -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = color
                )
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(14.dp)
        )
    }
}
