package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.RunTask
import com.example.engine.TaskDagEngine
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DagGraphCanvasSection(
    tasks: List<RunTask>,
    modifier: Modifier = Modifier
) {
    val layers = remember(tasks) { TaskDagEngine.computeTopologicalLayers(tasks) }
    var selectedTaskKey by rememberSaveable { mutableStateOf(tasks.firstOrNull()?.taskKey.orEmpty()) }
    val inspectedTask = tasks.firstOrNull { it.taskKey == selectedTaskKey } ?: tasks.firstOrNull()

    val anyActive = tasks.any { it.status == "in_progress" || it.status == "verifying" }
    val pulseTransition = rememberInfiniteTransition(label = "dag_active_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = if (anyActive) 0.85f else 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val errorColor = MaterialTheme.colorScheme.error
    val outlineColor = MaterialTheme.colorScheme.outline
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    val selectedHighlight = MaterialTheme.colorScheme.secondary

    val maxRowsInLayer = (layers.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
    val canvasWidthDp = (layers.size.coerceAtLeast(1) * 168).dp
    val canvasHeightDp = (maxRowsInLayer * 74 + 28).dp

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Visual Topological Bezier Graph Canvas
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .width(canvasWidthDp)
                        .height(canvasHeightDp)
                        .testTag("dag_topological_canvas")
                ) {
                    if (layers.isEmpty()) return@Canvas

                    val colCount = layers.size
                    val colSlotW = size.width / colCount.toFloat()
                    val nodeW = (colSlotW * 0.72f).coerceIn(80f, size.width)
                    val nodeH = (size.height / (maxRowsInLayer + 0.6f)).coerceAtMost(110f)

                    val centers = mutableMapOf<String, Offset>()
                    val nodeRects = mutableMapOf<String, Pair<Offset, Size>>()

                    layers.forEachIndexed { colIdx, colTasks ->
                        val rowSlotH = size.height / colTasks.size.toFloat()
                        val left = colIdx * colSlotW + (colSlotW - nodeW) / 2f
                        colTasks.forEachIndexed { rowIdx, task ->
                            val centerY = rowIdx * rowSlotH + rowSlotH / 2f
                            val top = centerY - nodeH / 2f
                            centers[task.taskKey] = Offset(left + nodeW / 2f, centerY)
                            nodeRects[task.taskKey] = Offset(left, top) to Size(nodeW, nodeH)
                        }
                    }

                    // Draw directed cubic Bezier dependency edges first
                    tasks.forEach { targetTask ->
                        val targetRect = nodeRects[targetTask.taskKey] ?: return@forEach
                        val endPoint = Offset(
                            x = targetRect.first.x,
                            y = targetRect.first.y + targetRect.second.height / 2f
                        )
                        targetTask.dependsOn.forEach { depKey ->
                            val srcRect = nodeRects[depKey] ?: return@forEach
                            val startPoint = Offset(
                                x = srcRect.first.x + srcRect.second.width,
                                y = srcRect.first.y + srcRect.second.height / 2f
                            )
                            val midX = (startPoint.x + endPoint.x) / 2f
                            val edgePath = Path().apply {
                                moveTo(startPoint.x, startPoint.y)
                                cubicTo(
                                    midX, startPoint.y,
                                    midX, endPoint.y,
                                    endPoint.x, endPoint.y
                                )
                            }
                            val edgeColor = when (targetTask.status) {
                                "completed" -> tertiaryColor.copy(alpha = 0.85f)
                                "in_progress", "verifying" -> primaryColor
                                "failed" -> errorColor
                                else -> outlineColor
                            }
                            drawPath(
                                path = edgePath,
                                color = edgeColor,
                                style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                            )
                            // Terminal connector dot on downstream target port
                            drawCircle(
                                color = edgeColor,
                                radius = 5.5f,
                                center = endPoint
                            )
                        }
                    }

                    // Draw task nodes & active worktree pulse rings
                    tasks.forEach { task ->
                        val (topLeft, boxSize) = nodeRects[task.taskKey] ?: return@forEach
                        val isRunning = task.status == "in_progress" || task.status == "verifying"
                        val isSelected = inspectedTask?.taskKey == task.taskKey

                        val statusColor = when (task.status) {
                            "completed" -> tertiaryColor
                            "in_progress", "verifying" -> primaryColor
                            "failed" -> errorColor
                            else -> outlineColor
                        }

                        if (isRunning) {
                            drawRoundRect(
                                color = primaryColor.copy(alpha = pulseAlpha * 0.35f),
                                topLeft = Offset(topLeft.x - 6f, topLeft.y - 6f),
                                size = Size(boxSize.width + 12f, boxSize.height + 12f),
                                cornerRadius = CornerRadius(20f, 20f)
                            )
                        }

                        drawRoundRect(
                            color = surfaceVariantColor,
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = CornerRadius(14f, 14f)
                        )

                        drawRoundRect(
                            color = if (isSelected) selectedHighlight else statusColor,
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = CornerRadius(14f, 14f),
                            style = Stroke(width = if (isSelected || isRunning) 4f else 2.2f)
                        )

                        // Status LED indicator inside top-left of node
                        drawCircle(
                            color = statusColor,
                            radius = 6.5f,
                            center = Offset(topLeft.x + 18f, topLeft.y + boxSize.height / 2f)
                        )

                        // Progress fill bar inside node bottom
                        val fillRatio = when (task.status) {
                            "completed" -> 1f
                            "verifying" -> 0.78f
                            "in_progress" -> 0.48f
                            "failed" -> 1f
                            else -> 0.12f
                        }
                        val barMargin = 14f
                        val maxBarW = (boxSize.width - barMargin * 2 - 18f).coerceAtLeast(12f)
                        drawRoundRect(
                            color = statusColor.copy(alpha = 0.75f),
                            topLeft = Offset(topLeft.x + 32f, topLeft.y + boxSize.height / 2f - 4f),
                            size = Size(maxBarW * fillRatio, 8f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                    }
                }
            }
        }

        // 2. Interactive 48.dp Accessible Node Selector Chips
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tasks.forEach { task ->
                val isSelected = inspectedTask?.taskKey == task.taskKey
                val statusPrefix = when (task.status) {
                    "completed" -> "PASS"
                    "failed" -> "FAIL"
                    "in_progress" -> "RUN"
                    "verifying" -> "VERIFY"
                    else -> "WAIT"
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedTaskKey = task.taskKey },
                    label = {
                        Text(
                            text = "[$statusPrefix] ${task.taskKey}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dag_node_chip_${task.taskKey}")
                )
            }
        }

        // 3. Inspected Node Telemetry Drawer
        AnimatedVisibility(visible = inspectedTask != null) {
            if (inspectedTask != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dag_inspected_node_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${inspectedTask.taskKey} • ${inspectedTask.status.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Attempts: ${inspectedTask.attempts} • ${inspectedTask.modelTier}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = inspectedTask.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Worktree: ${inspectedTask.worktreeBranch.ifBlank { "mainline" }} • Deps: ${
                                if (inspectedTask.dependsOn.isEmpty()) "root (rank 0)" else inspectedTask.dependsOn.joinToString(", ")
                            }",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (inspectedTask.verificationSpec.isNotBlank()) {
                            Text(
                                text = "Verify Contract: ${inspectedTask.verificationSpec}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (inspectedTask.summary.isNotBlank()) {
                            Text(
                                text = inspectedTask.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (inspectedTask.lastError.isNotBlank()) {
                            Text(
                                text = inspectedTask.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}
