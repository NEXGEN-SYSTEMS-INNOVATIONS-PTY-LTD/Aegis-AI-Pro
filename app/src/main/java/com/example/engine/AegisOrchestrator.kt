package com.example.engine

import android.util.Log
import com.example.data.AegisFirestoreRepository
import com.example.data.EngineeringMemory
import com.example.data.IntegrationPreferencesManager
import com.example.data.RunTask
import com.example.data.WorkspaceTemplates
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "AegisOrchestrator"

class AegisOrchestrator(
    private val repository: AegisFirestoreRepository,
    private val aiService: AegisAiService,
    private val integrations: IntegrationPreferencesManager
) {
    private val steeringQueue = ConcurrentLinkedQueue<String>()

    fun enqueueSteeringDirective(directive: String) {
        val clean = directive.trim()
        if (clean.isNotBlank()) {
            steeringQueue.add(clean)
        }
    }

    private fun drainSteeringDirectives(): List<String> {
        val drained = mutableListOf<String>()
        while (true) {
            val next = steeringQueue.poll() ?: break
            drained.add(next)
        }
        return drained
    }

    private data class WorktreeOutcome(
        val status: String, // "completed", "conflict_retry", "failed"
        val summary: String,
        val error: String,
        val inputTokens: Int,
        val outputTokens: Int
    )

    suspend fun executeRun(
        runId: String,
        goal: String,
        effort: String,
        parallelEnabled: Boolean,
        reviewEnabled: Boolean,
        memories: List<EngineeringMemory>,
        isResume: Boolean = false,
        initialSequence: Int = 0
    ) {
        steeringQueue.clear()
        val seq = AtomicInteger(initialSequence)
        var selectedModel = "gemini-4-hydrogen"
        var totalInTokens = 0
        var totalOutTokens = 0
        val tokenMutex = Mutex()
        val mergeMutex = Mutex()

        suspend fun addTokens(inTok: Int, outTok: Int) {
            tokenMutex.withLock {
                totalInTokens += inTok
                totalOutTokens += outTok
            }
        }

        suspend fun emitEvent(
            taskKey: String,
            type: String,
            title: String,
            detail: String,
            isError: Boolean = false
        ) {
            repository.appendRunEvent(
                runId = runId,
                taskKey = taskKey,
                eventType = type,
                title = title,
                detail = detail,
                errorFlag = isError,
                sequence = seq.incrementAndGet()
            )
        }

        try {
            selectedModel = integrations.configFlow.first().let { config ->
                if (config.aiProvider == "firebase") config.aiModel else "${config.aiProvider}/${config.aiModel}"
            }
            // 1. Ensure workspace has files (auto-seed Python Auth & Token Service if empty)
            var currentFiles = repository.fetchWorkspaceFilesSnapshot().getOrThrow()
            if (currentFiles.isEmpty()) {
                val defaultTemplate = WorkspaceTemplates.all.first()
                repository.seedStarterTemplate(defaultTemplate).getOrThrow()
                currentFiles = repository.fetchWorkspaceFilesSnapshot().getOrThrow()
                emitEvent(
                    taskKey = "",
                    type = "worktree",
                    title = "Bootstrapped starter repository: ${defaultTemplate.title}",
                    detail = "Seeded ${currentFiles.size} workspace files for AST indexing."
                )
            }

            val baseCheckpoint: Map<String, String> = currentFiles.associate { it.path to it.content }
            val mainBranchMap: MutableMap<String, String> = baseCheckpoint.toMutableMap()

            val memoriesSummary = MemoryContextSelector.select(memories, goal, maxEntries = 6)
                .joinToString("\n\n") { mem ->
                    "- [${mem.category.uppercase()}] ${mem.title}: ${mem.content.take(320)}\n" +
                        "  Source/scope: ${mem.relatedFiles.ifBlank { "user memory" }.take(140)}"
                }

            emitEvent(
                taskKey = "",
                type = "run_started",
                title = if (isResume) "Resumed autonomous engineering run" else "Initialized autonomous engineering run",
                detail = "Effort: $effort | Parallel worktrees: $parallelEnabled | Adversarial review: $reviewEnabled"
            )

            // 2. Plan or load existing DAG tasks
            var tasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
            if (tasks.isEmpty()) {
                val initialRepoMap = RepoAnalyzer.generateRepoMapFromMap(mainBranchMap)
                val planned = aiService.planTaskDag(
                    goal = goal,
                    effort = effort,
                    repoMap = initialRepoMap,
                    memoriesSummary = memoriesSummary
                )
                addTokens(planned.estimatedInputTokens, planned.estimatedOutputTokens)

                emitEvent(
                    taskKey = "",
                    type = "thinking",
                    title = "Architectural DAG decomposition (${planned.modelUsed})",
                    detail = planned.thinkingSummary
                )

                planned.tasks.forEachIndexed { idx, spec ->
                    val branch = "aegis/${runId.takeLast(6)}/${spec.taskKey}"
                    repository.createRunTask(
                        runId = runId,
                        taskKey = spec.taskKey,
                        title = spec.title,
                        description = spec.description,
                        verificationSpec = spec.verificationSpec,
                        dependsOn = spec.dependsOn,
                        worktreeBranch = branch,
                        modelTier = selectedModel,
                        orderIndex = idx
                    ).getOrThrow()
                }
                tasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
                emitEvent(
                    taskKey = "",
                    type = "dag_updated",
                    title = "Constructed validated acyclic DAG (${tasks.size} task(s))",
                    detail = tasks.joinToString("\n") { t ->
                        val deps = if (t.dependsOn.isEmpty()) "root" else "dependsOn=${t.dependsOn}"
                        "• ${t.taskKey}: ${t.title} ($deps)"
                    }
                )
            } else if (isResume) {
                // Reset any interrupted in_progress/verifying/failed tasks back to pending for clean crash recovery
                for (t in tasks) {
                    if (t.status != "completed") {
                        repository.updateRunTask(
                            taskDocId = t.id,
                            status = "pending",
                            attempts = t.attempts,
                            worktreeBranch = t.worktreeBranch,
                            modelTier = t.modelTier,
                            summary = t.summary,
                            lastError = ""
                        ).getOrThrow()
                    }
                }
                tasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
            }

            var reviewRound = 0
            var finalVerdict = if (reviewEnabled) "pending" else "skipped"
            var finalReviewSummary = if (reviewEnabled) "" else "Zero-context adversarial review disabled for this run."

            // 3. Outer Plan-Act-Verify + Zero-Context Adversarial Review Loop
            while (true) {
                currentCoroutineContext().ensureActive()

                // Execute DAG frontier waves until all tasks complete or block
                while (true) {
                    currentCoroutineContext().ensureActive()
                    tasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
                    val completedCount = tasks.count { it.status == "completed" }

                    repository.updateRunProgress(
                        runId = runId,
                        status = "running",
                        taskCount = tasks.size,
                        completedTaskCount = completedCount,
                        reviewRounds = reviewRound,
                        reviewVerdict = finalVerdict,
                        reviewSummary = finalReviewSummary,
                        unifiedDiff = RepoAnalyzer.computeUnifiedDiff(baseCheckpoint, mainBranchMap),
                        auditReport = "",
                        inputTokens = totalInTokens,
                        outputTokens = totalOutTokens
                    )

                    if (TaskDagEngine.isAllCompleted(tasks)) break
                    val ready = TaskDagEngine.readyTasks(tasks)
                    if (ready.isEmpty()) {
                        throw IllegalStateException(
                            "DAG execution halted due to unresolved upstream task failure."
                        )
                    }

                    val batch = if (parallelEnabled) ready.take(3) else listOf(ready.first())
                    if (batch.size > 1) {
                        emitEvent(
                            taskKey = "",
                            type = "worktree",
                            title = "Scheduling ${batch.size} parallel isolated worktrees",
                            detail = batch.joinToString(", ") { "${it.taskKey} -> ${it.worktreeBranch}" }
                        )
                    }

                    val outcomes = coroutineScope {
                        batch.map { task ->
                            async {
                                executeSingleTaskInWorktree(
                                    runId = runId,
                                    goal = goal,
                                    effort = effort,
                                    task = task,
                                    memoriesSummary = memoriesSummary,
                                    mainBranchMap = mainBranchMap,
                                    mergeMutex = mergeMutex,
                                    emitEvent = ::emitEvent
                                )
                            }
                        }.awaitAll()
                    }

                    for (o in outcomes) {
                        addTokens(o.inputTokens, o.outputTokens)
                    }
                    val fatalFailure = outcomes.firstOrNull { it.status == "failed" }
                    if (fatalFailure != null) {
                        throw IllegalStateException(fatalFailure.error.ifBlank { "Task failed after retry & model escalation." })
                    }
                }

                // All current DAG tasks completed! Compute unified diff against base checkpoint
                val currentDiff = RepoAnalyzer.computeUnifiedDiff(baseCheckpoint, mainBranchMap)
                if (!reviewEnabled || currentDiff.isBlank()) {
                    if (reviewEnabled && currentDiff.isBlank()) {
                        finalVerdict = "approve"
                        finalReviewSummary = "Workspace already satisfies target invariants; zero diff hunks produced."
                    }
                    break
                }

                reviewRound += 1
                tasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
                repository.updateRunProgress(
                    runId = runId,
                    status = "reviewing",
                    taskCount = tasks.size,
                    completedTaskCount = tasks.count { it.status == "completed" },
                    reviewRounds = reviewRound,
                    reviewVerdict = "pending",
                    reviewSummary = "Running zero-context adversarial review (Round $reviewRound)…",
                    unifiedDiff = currentDiff,
                    auditReport = "",
                    inputTokens = totalInTokens,
                    outputTokens = totalOutTokens
                )

                val diagOverview = mainBranchMap.entries.joinToString("\n") { (p, body) ->
                    val d = RepoAnalyzer.runStaticDiagnostics(p, AegisFirestoreRepository.inferLanguage(p), body)
                    "$p: ${d.report}"
                }
                val reviewResult = aiService.runAdversarialReview(
                    goal = goal,
                    repoMap = RepoAnalyzer.generateRepoMapFromMap(mainBranchMap),
                    unifiedDiff = currentDiff,
                    diagnosticsSummary = diagOverview
                )
                addTokens(reviewResult.estimatedInputTokens, reviewResult.estimatedOutputTokens)

                finalVerdict = reviewResult.verdict
                finalReviewSummary = buildString {
                    append(reviewResult.summary.trim())
                    if (reviewResult.findings.isNotEmpty()) {
                        append("\n\n### Findings\n")
                        reviewResult.findings.forEach { f ->
                            append("- **[${f.severity.uppercase()}] `${f.file}:${f.line}`**: ${f.issue}\n  - Fix: ${f.fix}\n")
                        }
                    }
                }

                emitEvent(
                    taskKey = "",
                    type = "adversarial_review",
                    title = "Principal Adversarial Review Round $reviewRound: ${reviewResult.verdict.uppercase()}",
                    detail = finalReviewSummary,
                    isError = reviewResult.verdict == "request_changes"
                )

                if (reviewResult.verdict == "approve" || reviewRound >= 2) {
                    break
                }

                val remediationSpecs = TaskDagEngine.buildRemediationTasks(
                    round = reviewRound,
                    findings = reviewResult.findings,
                    existingTasks = tasks
                )
                if (remediationSpecs.isEmpty()) {
                    finalVerdict = "approve"
                    break
                }

                val baseOrder = tasks.size
                remediationSpecs.forEachIndexed { idx, spec ->
                    repository.createRunTask(
                        runId = runId,
                        taskKey = spec.taskKey,
                        title = spec.title,
                        description = spec.description,
                        verificationSpec = spec.verificationSpec,
                        dependsOn = spec.dependsOn,
                        worktreeBranch = "aegis/${runId.takeLast(6)}/${spec.taskKey}",
                        modelTier = "$selectedModel (review-remediation)",
                        orderIndex = baseOrder + idx
                    ).getOrThrow()
                }
                emitEvent(
                    taskKey = "",
                    type = "dag_updated",
                    title = "Injected ${remediationSpecs.size} dynamic remediation task(s) into DAG",
                    detail = remediationSpecs.joinToString("\n") { "• ${it.taskKey}: ${it.title}" }
                )
            }

            // 4. Finalize Delivery Report & Single Atomic Terminal Run Update (`status = "completed"`)
            val finalTasks = repository.fetchRunTasksSnapshot(runId).getOrThrow()
            val finalDiff = RepoAnalyzer.computeUnifiedDiff(baseCheckpoint, mainBranchMap)
            val changedFilesCount = (baseCheckpoint.keys + mainBranchMap.keys)
                .distinct()
                .count { baseCheckpoint[it] != mainBranchMap[it] }

            val reportMd = RepoAnalyzer.renderAuditReport(
                runId = runId,
                goal = goal,
                status = "completed",
                effort = effort,
                parallelEnabled = parallelEnabled,
                tasks = finalTasks,
                reviewVerdict = finalVerdict,
                reviewRounds = reviewRound,
                reviewSummary = finalReviewSummary,
                inputTokens = totalInTokens,
                outputTokens = totalOutTokens,
                changedFilesCount = changedFilesCount
            )

            emitEvent(
                taskKey = "",
                type = "run_finished",
                title = "Run completed ($changedFilesCount file(s) changed, verdict: ${finalVerdict.uppercase()})",
                detail = "Tokens: $totalInTokens in / $totalOutTokens out"
            )

            // Optional outbound notifications (Slack Webhook & GitHub Issue comment) before terminal lock
            val dispatchLogs = integrations.dispatchRunNotifications(
                runId = runId,
                goal = goal,
                status = "completed",
                summaryMarkdown = reportMd.take(3_500)
            )
            if (dispatchLogs.isNotEmpty()) {
                emitEvent(
                    taskKey = "",
                    type = "tool_result",
                    title = "Dispatched outbound webhook notifications",
                    detail = dispatchLogs.joinToString("\n")
                )
            }

            // CRITICAL: Terminal state lock (`status = "completed"`) MUST be the final write to `runs/{runId}`
            repository.updateRunProgress(
                runId = runId,
                status = "completed",
                taskCount = finalTasks.size,
                completedTaskCount = finalTasks.count { it.status == "completed" },
                reviewRounds = reviewRound,
                reviewVerdict = finalVerdict,
                reviewSummary = finalReviewSummary,
                unifiedDiff = finalDiff,
                auditReport = reportMd,
                inputTokens = totalInTokens,
                outputTokens = totalOutTokens
            ).getOrThrow()

        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Autonomous run timed out", e)
            val msg = "Firebase AI generation timed out after primary and fallback attempts."
            emitEvent("", "task_failed", "Run timed out", msg, isError = true)
            val snapTasks = repository.fetchRunTasksSnapshot(runId).getOrDefault(emptyList())
            repository.updateRunProgress(
                runId = runId,
                status = "failed",
                taskCount = snapTasks.size,
                completedTaskCount = snapTasks.count { it.status == "completed" },
                reviewRounds = 0,
                reviewVerdict = "pending",
                reviewSummary = msg,
                unifiedDiff = "",
                auditReport = "",
                inputTokens = totalInTokens,
                outputTokens = totalOutTokens
            )
            throw IllegalStateException(msg, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Autonomous run failed", e)
            val msg = e.localizedMessage ?: "Autonomous engineering run failed."
            emitEvent("", "task_failed", "Run failed", msg, isError = true)
            val snapTasks = repository.fetchRunTasksSnapshot(runId).getOrDefault(emptyList())
            repository.updateRunProgress(
                runId = runId,
                status = "failed",
                taskCount = snapTasks.size,
                completedTaskCount = snapTasks.count { it.status == "completed" },
                reviewRounds = 0,
                reviewVerdict = "pending",
                reviewSummary = msg,
                unifiedDiff = "",
                auditReport = "",
                inputTokens = totalInTokens,
                outputTokens = totalOutTokens
            )
            throw e
        }
    }

    private suspend fun executeSingleTaskInWorktree(
        runId: String,
        goal: String,
        effort: String,
        task: RunTask,
        memoriesSummary: String,
        mainBranchMap: MutableMap<String, String>,
        mergeMutex: Mutex,
        emitEvent: suspend (String, String, String, String, Boolean) -> Unit
    ): WorktreeOutcome {
        val maxAttempts = 2
        val maxStepsPerAttempt = when (effort) {
            "low" -> 3
            "medium" -> 4
            "max" -> 6
            else -> 5
        }
        var taskInTokens = 0
        var taskOutTokens = 0
        var lastFailureReason = task.lastError

        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val escalated = attempt > 1 || effort == "max" || task.taskKey.startsWith("remediate_")
            val tierLabel = if (escalated) "gemini-4-hydrogen (MEDIUM)" else "gemini-4-hydrogen (LOW)"

            // Clone isolated worktree snapshot from main branch
            val worktreeBase = mergeMutex.withLock { mainBranchMap.toMap() }
            val worktree = worktreeBase.toMutableMap()

            repository.updateRunTask(
                taskDocId = task.id,
                status = "in_progress",
                attempts = task.attempts + attempt,
                worktreeBranch = task.worktreeBranch,
                modelTier = tierLabel,
                summary = "",
                lastError = lastFailureReason
            )

            emitEvent(
                task.taskKey,
                "worktree",
                "Checked out isolated worktree `${task.worktreeBranch}` (Attempt $attempt/$maxAttempts)",
                "Model tier: $tierLabel",
                false
            )

            val transcript = mutableListOf<String>()
            val activeSteering = mutableListOf<String>()
            var taskCompletedCleanly = false
            var completionNote = ""
            var mutatedAnyFile = false

            try {
                for (step in 1..maxStepsPerAttempt) {
                    currentCoroutineContext().ensureActive()
                    val freshSteering = drainSteeringDirectives()
                    if (freshSteering.isNotEmpty()) {
                        activeSteering.addAll(freshSteering)
                        emitEvent(
                            task.taskKey,
                            "steering_applied",
                            "Applied live operator steering directive",
                            freshSteering.joinToString("\n"),
                            false
                        )
                    }

                    // Automatic Series-5 style context compaction when tool observations exceed 5,500 chars
                    val totalTranscriptChars = transcript.sumOf { it.length }
                    if (transcript.size >= 4 && totalTranscriptChars > 5_500) {
                        val toCompactCount = transcript.size - 2
                        val olderSlice = transcript.take(toCompactCount)
                        val recentTail = transcript.drop(toCompactCount)
                        runCatching {
                            val (compactedSummary, tokPair) = aiService.compactTranscriptHistory(
                                taskKey = task.taskKey,
                                olderEntries = olderSlice
                            )
                            taskInTokens += tokPair.first
                            taskOutTokens += tokPair.second
                            if (compactedSummary.isNotBlank()) {
                                transcript.clear()
                                transcript.add("[COMPACTED STEPS 1..$toCompactCount]:\n$compactedSummary")
                                transcript.addAll(recentTail)
                                val savedChars = (totalTranscriptChars - transcript.sumOf { it.length }).coerceAtLeast(0)
                                emitEvent(
                                    task.taskKey,
                                    "thinking",
                                    "Compacted context history via gemini-3.5-flash-lite ($savedChars chars saved)",
                                    compactedSummary,
                                    false
                                )
                            }
                        }
                    }

                    val decision = aiService.executeTaskStep(
                        goal = goal,
                        task = task.copy(lastError = lastFailureReason),
                        stepNumber = step,
                        maxSteps = maxStepsPerAttempt,
                        escalated = escalated,
                        repoMap = RepoAnalyzer.generateRepoMapFromMap(worktree),
                        memoriesSummary = memoriesSummary,
                        worktreeFiles = worktree,
                        stepTranscript = transcript,
                        steeringDirectives = activeSteering
                    )
                    taskInTokens += decision.estimatedInputTokens
                    taskOutTokens += decision.estimatedOutputTokens

                    if (decision.thinkingSummary.isNotBlank()) {
                        emitEvent(
                            task.taskKey,
                            "thinking",
                            "Step $step reasoning (${decision.modelUsed})",
                            decision.thinkingSummary,
                            false
                        )
                    }

                    when (decision.actionType) {
                        "read_file" -> {
                            val safePath = runCatching {
                                AegisFirestoreRepository.normalizeSafePath(decision.targetPath)
                            }.getOrDefault(decision.targetPath.trim())
                            val content = worktree[safePath]
                            val obs = if (content != null) {
                                "Read `$safePath` (${content.lines().size} lines):\n${content.take(6_000)}"
                            } else {
                                "File `$safePath` not found in worktree. Available: ${worktree.keys.joinToString()}"
                            }
                            transcript.add("Step $step [read_file $safePath]: $obs")
                            emitEvent(task.taskKey, "tool_call", "read_file `$safePath`", obs.take(500), content == null)
                        }

                        "search_code" -> {
                            val query = decision.searchPattern.ifBlank { decision.targetPath }
                            val matches = RepoAnalyzer.searchCodeInMap(worktree, query)
                            transcript.add("Step $step [search_code '$query']:\n$matches")
                            emitEvent(task.taskKey, "tool_call", "search_code `$query`", matches.take(800), false)
                        }

                        "edit_file" -> {
                            val safePath = AegisFirestoreRepository.normalizeSafePath(decision.targetPath)
                            val existing = worktree[safePath]
                            if (existing == null) {
                                val err = "Cannot edit `$safePath`: file does not exist (use write_file to create new files)."
                                transcript.add("Step $step [edit_file ERROR]: $err")
                                emitEvent(task.taskKey, "tool_result", "edit_file failed on `$safePath`", err, true)
                            } else if (decision.oldStr.isBlank() || !existing.contains(decision.oldStr)) {
                                val err = "Exact `oldStr` match not found in `$safePath`. Inspect exact lines via read_file."
                                transcript.add("Step $step [edit_file ERROR]: $err")
                                emitEvent(task.taskKey, "tool_result", "edit_file mismatch on `$safePath`", err, true)
                            } else {
                                val occurrences = existing.split(decision.oldStr).size - 1
                                if (occurrences > 1) {
                                    val err = "Ambiguous `oldStr` matched $occurrences locations in `$safePath`; include more surrounding lines."
                                    transcript.add("Step $step [edit_file ERROR]: $err")
                                    emitEvent(task.taskKey, "tool_result", "edit_file ambiguous in `$safePath`", err, true)
                                } else {
                                    val updated = existing.replaceFirst(decision.oldStr, decision.newStr)
                                    worktree[safePath] = updated
                                    mutatedAnyFile = true
                                    val diag = RepoAnalyzer.runStaticDiagnostics(
                                        safePath,
                                        AegisFirestoreRepository.inferLanguage(safePath),
                                        updated
                                    )
                                    transcript.add("Step $step [edit_file $safePath]: Applied edit. Static diagnostics: ${diag.report}")
                                    emitEvent(
                                        task.taskKey,
                                        "diagnostics",
                                        "Edited `$safePath` — Diagnostics: ${if (diag.warningCount == 0) "CLEAN" else "${diag.warningCount} warning(s)"}",
                                        diag.report,
                                        diag.warningCount > 0
                                    )
                                }
                            }
                        }

                        "write_file" -> {
                            val safePath = AegisFirestoreRepository.normalizeSafePath(decision.targetPath)
                            val newBody = decision.content
                            if (newBody.isBlank()) {
                                val err = "Refused empty `write_file` content for `$safePath`."
                                transcript.add("Step $step [write_file ERROR]: $err")
                                emitEvent(task.taskKey, "tool_result", err, err, true)
                            } else {
                                worktree[safePath] = newBody
                                mutatedAnyFile = true
                                val diag = RepoAnalyzer.runStaticDiagnostics(
                                    safePath,
                                    AegisFirestoreRepository.inferLanguage(safePath),
                                    newBody
                                )
                                transcript.add("Step $step [write_file $safePath]: Wrote ${newBody.lines().size} lines. Static diagnostics: ${diag.report}")
                                emitEvent(
                                    task.taskKey,
                                    "diagnostics",
                                    "Wrote `$safePath` — Diagnostics: ${if (diag.warningCount == 0) "CLEAN" else "${diag.warningCount} warning(s)"}",
                                    diag.report,
                                    diag.warningCount > 0
                                )
                            }
                        }

                        "record_memory" -> {
                            if (decision.memoryTitle.isNotBlank() && decision.memoryBody.isNotBlank()) {
                                repository.saveMemory(
                                    existingId = null,
                                    category = decision.memoryCategory,
                                    title = decision.memoryTitle,
                                    content = decision.memoryBody,
                                    relatedFiles = decision.targetPath
                                )
                                transcript.add("Step $step [record_memory]: Saved '${decision.memoryTitle}'.")
                                emitEvent(
                                    task.taskKey,
                                    "tool_result",
                                    "Recorded architectural memory: ${decision.memoryTitle}",
                                    decision.memoryBody,
                                    false
                                )
                            }
                        }

                        "complete_task" -> {
                            repository.updateRunTask(
                                taskDocId = task.id,
                                status = "verifying",
                                attempts = task.attempts + attempt,
                                worktreeBranch = task.worktreeBranch,
                                modelTier = decision.modelUsed,
                                summary = decision.completionSummary,
                                lastError = ""
                            )
                            val syntaxErrors = findBlockingSyntaxDiagnostics(worktreeBase, worktree)
                            if (syntaxErrors.isNotEmpty() && step < maxStepsPerAttempt) {
                                val err = "Verification blocked completion due to syntax diagnostics:\n$syntaxErrors"
                                transcript.add("Step $step [VERIFY FAILED]: $err")
                                emitEvent(task.taskKey, "diagnostics", "Pre-commit verification caught syntax issue", err, true)
                            } else if (syntaxErrors.isNotEmpty()) {
                                throw IllegalStateException("Syntax verification failed:\n$syntaxErrors")
                            } else {
                                taskCompletedCleanly = true
                                completionNote = decision.completionSummary.ifBlank {
                                    "Completed `${task.title}` and verified static diagnostics."
                                }
                                break
                            }
                        }
                    }
                }

                // If step budget ended after clean file mutations with zero blocking syntax diagnostics, verify & accept
                if (!taskCompletedCleanly && mutatedAnyFile) {
                    val syntaxErrors = findBlockingSyntaxDiagnostics(worktreeBase, worktree)
                    if (syntaxErrors.isEmpty()) {
                        taskCompletedCleanly = true
                        completionNote = "Applied and verified worktree changes for `${task.title}`."
                    } else {
                        throw IllegalStateException("Step budget exhausted with unresolved syntax diagnostics:\n$syntaxErrors")
                    }
                }

                if (!taskCompletedCleanly) {
                    throw IllegalStateException("Task did not reach verified completion within $maxStepsPerAttempt steps.")
                }

                // Atomic Merge of Isolated Worktree back into Main Branch under Mutex
                val changedPaths = (worktreeBase.keys + worktree.keys)
                    .distinct()
                    .filter { worktreeBase[it] != worktree[it] }

                val mergeConflictPath: String? = mergeMutex.withLock {
                    val conflict = changedPaths.firstOrNull { path ->
                        mainBranchMap[path] != worktreeBase[path]
                    }
                    if (conflict != null) {
                        conflict
                    } else {
                        for (path in changedPaths) {
                            val updatedText = worktree[path]
                            if (updatedText != null) {
                                mainBranchMap[path] = updatedText
                                repository.saveWorkspaceFile(path, updatedText).getOrThrow()
                            }
                        }
                        null
                    }
                }

                if (mergeConflictPath != null) {
                    // Parallel sibling modified the same file! Re-queue this task as `pending` for clean sequential wave
                    val conflictMsg = "Parallel worktree conflict on `$mergeConflictPath`; re-queuing `${task.taskKey}` against merged mainline."
                    repository.updateRunTask(
                        taskDocId = task.id,
                        status = "pending",
                        attempts = task.attempts + attempt,
                        worktreeBranch = task.worktreeBranch,
                        modelTier = tierLabel,
                        summary = "",
                        lastError = conflictMsg
                    )
                    emitEvent(task.taskKey, "worktree", "Worktree conflict detected — auto-requeued", conflictMsg, false)
                    return WorktreeOutcome(
                        status = "conflict_retry",
                        summary = conflictMsg,
                        error = "",
                        inputTokens = taskInTokens,
                        outputTokens = taskOutTokens
                    )
                }

                repository.updateRunTask(
                    taskDocId = task.id,
                    status = "completed",
                    attempts = task.attempts + attempt,
                    worktreeBranch = task.worktreeBranch,
                    modelTier = tierLabel,
                    summary = completionNote,
                    lastError = ""
                )
                emitEvent(
                    task.taskKey,
                    "task_completed",
                    "Merged `${task.worktreeBranch}` (${changedPaths.size} file(s) updated)",
                    completionNote,
                    false
                )
                return WorktreeOutcome(
                    status = "completed",
                    summary = completionNote,
                    error = "",
                    inputTokens = taskInTokens,
                    outputTokens = taskOutTokens
                )

            } catch (e: CancellationException) {
                if (e !is TimeoutCancellationException) throw e
                lastFailureReason = "Model step timed out on attempt $attempt."
                emitEvent(
                    task.taskKey,
                    "worktree",
                    "Rolled back worktree `${task.worktreeBranch}` after timeout (Attempt $attempt)",
                    lastFailureReason,
                    true
                )
            } catch (e: Exception) {
                lastFailureReason = e.localizedMessage ?: "Verification failure on attempt $attempt."
                emitEvent(
                    task.taskKey,
                    "worktree",
                    "Rolled back isolated worktree `${task.worktreeBranch}` (Attempt $attempt/$maxAttempts)",
                    lastFailureReason,
                    true
                )
            }
        }

        // Retries exhausted — isolated worktree changes were never merged, preserving clean mainline checkpoint
        repository.updateRunTask(
            taskDocId = task.id,
            status = "failed",
            attempts = task.attempts + maxAttempts,
            worktreeBranch = task.worktreeBranch,
            modelTier = "gemini-4-hydrogen (MEDIUM)",
            summary = "",
            lastError = lastFailureReason
        )
        emitEvent(
            task.taskKey,
            "task_failed",
            "Task `${task.taskKey}` failed after model escalation & worktree rollback",
            lastFailureReason,
            true
        )
        return WorktreeOutcome(
            status = "failed",
            summary = "",
            error = lastFailureReason,
            inputTokens = taskInTokens,
            outputTokens = taskOutTokens
        )
    }

    private fun findBlockingSyntaxDiagnostics(
        before: Map<String, String>,
        after: Map<String, String>
    ): String {
        val errors = mutableListOf<String>()
        for ((path, content) in after) {
            if (before[path] == content) continue
            val diag = RepoAnalyzer.runStaticDiagnostics(
                path,
                AegisFirestoreRepository.inferLanguage(path),
                content
            )
            if (diag.report.contains("[SYNTAX-") || diag.report.contains("[JSON-001]") || diag.report.contains("[SEC-")) {
                errors.add(diag.report)
            }
        }
        return errors.joinToString("\n")
    }
}
