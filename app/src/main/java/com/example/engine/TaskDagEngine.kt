package com.example.engine

import com.example.data.RunTask

data class PlannedTaskSpec(
    val taskKey: String,
    val title: String,
    val description: String,
    val verificationSpec: String,
    val dependsOn: List<String>
)

data class AdversarialFinding(
    val severity: String,
    val file: String,
    val line: Int,
    val issue: String,
    val fix: String
)

object TaskDagEngine {

    fun sanitizeTaskKey(raw: String, fallbackIndex: Int): String {
        return raw.trim()
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .take(48)
            .ifBlank { "task_$fallbackIndex" }
    }

    /**
     * Normalizes planned tasks, strips unknown or self dependencies, and verifies acyclic DAG structure via DFS.
     * If the LLM emitted a back-edge cycle, the cycle-inducing edge is pruned deterministically so execution never deadlocks.
     */
    fun validateAndNormalizePlan(rawTasks: List<PlannedTaskSpec>): List<PlannedTaskSpec> {
        if (rawTasks.isEmpty()) return emptyList()

        val seenKeys = LinkedHashSet<String>()
        val normalized = mutableListOf<PlannedTaskSpec>()

        rawTasks.take(12).forEachIndexed { idx, spec ->
            var key = sanitizeTaskKey(spec.taskKey, idx + 1)
            if (key in seenKeys) {
                key = "${key}_${idx + 1}"
            }
            seenKeys.add(key)
            normalized.add(
                spec.copy(
                    taskKey = key,
                    title = spec.title.trim().ifBlank { "Task ${idx + 1}" }.take(240),
                    description = spec.description.trim().ifBlank { spec.title.ifBlank { key } }.take(4_000),
                    verificationSpec = spec.verificationSpec.trim().ifBlank { "Static diagnostics CLEAN (0 warnings)" }.take(600)
                )
            )
        }

        // Prune unknown or self-referential dependencies
        val byKey = normalized.associateBy { it.taskKey }.toMutableMap()
        for (key in seenKeys) {
            val item = byKey.getValue(key)
            val cleanDeps = item.dependsOn
                .map { sanitizeTaskKey(it, 0) }
                .filter { it in seenKeys && it != key }
                .distinct()
            byKey[key] = item.copy(dependsOn = cleanDeps)
        }

        // DFS cycle detection & back-edge pruning
        val color = mutableMapOf<String, Int>() // 0 = unvisited, 1 = visiting, 2 = visited
        fun dfsScrub(nodeKey: String) {
            color[nodeKey] = 1
            val current = byKey.getValue(nodeKey)
            val safeDeps = mutableListOf<String>()
            for (dep in current.dependsOn) {
                when (color[dep] ?: 0) {
                    1 -> {
                        // Back-edge cycle detected; drop this back-edge to preserve strict DAG invariant
                    }
                    0 -> {
                        safeDeps.add(dep)
                        dfsScrub(dep)
                    }
                    else -> safeDeps.add(dep)
                }
            }
            byKey[nodeKey] = current.copy(dependsOn = safeDeps)
            color[nodeKey] = 2
        }

        for (key in seenKeys) {
            if ((color[key] ?: 0) == 0) {
                dfsScrub(key)
            }
        }

        return seenKeys.map { byKey.getValue(it) }
    }

    /**
     * Checks whether an explicit task list contains any dependency cycle (used by unit tests & assertions).
     */
    fun hasCycle(tasks: List<PlannedTaskSpec>): Boolean {
        val map = tasks.associateBy { it.taskKey }
        val state = mutableMapOf<String, Int>()
        fun visit(k: String): Boolean {
            state[k] = 1
            val node = map[k] ?: run {
                state[k] = 2
                return false
            }
            for (dep in node.dependsOn) {
                val depState = state[dep] ?: 0
                if (depState == 1) return true
                if (depState == 0 && visit(dep)) return true
            }
            state[k] = 2
            return false
        }
        return map.keys.any { (state[it] ?: 0) == 0 && visit(it) }
    }

    /**
     * Returns all pending tasks whose upstream dependencies have all reached `completed`.
     */
    fun readyTasks(tasks: List<RunTask>): List<RunTask> {
        val statusByKey = tasks.associate { it.taskKey to it.status }
        return tasks
            .filter { it.status == "pending" }
            .filter { task ->
                task.dependsOn.all { depKey -> statusByKey[depKey] == "completed" }
            }
            .sortedBy { it.orderIndex }
    }

    fun isAllCompleted(tasks: List<RunTask>): Boolean =
        tasks.isNotEmpty() && tasks.all { it.status == "completed" }

    fun isBlocked(tasks: List<RunTask>): Boolean {
        if (tasks.isEmpty() || isAllCompleted(tasks)) return false
        val anyRunning = tasks.any { it.status == "in_progress" || it.status == "verifying" }
        return !anyRunning && readyTasks(tasks).isEmpty()
    }

    /**
     * Groups DAG tasks into topological depth layers (Rank 0 roots -> Rank K leaves) for visual graph layout.
     */
    fun computeTopologicalLayers(tasks: List<RunTask>): List<List<RunTask>> {
        if (tasks.isEmpty()) return emptyList()
        val byKey = tasks.associateBy { it.taskKey }
        val memoDepth = mutableMapOf<String, Int>()
        val visiting = mutableSetOf<String>()

        fun depthOf(key: String): Int {
            memoDepth[key]?.let { return it }
            if (!visiting.add(key)) return 0
            val node = byKey[key] ?: run {
                visiting.remove(key)
                return 0
            }
            val validDeps = node.dependsOn.filter { it in byKey && it != key }
            val d = if (validDeps.isEmpty()) {
                0
            } else {
                1 + (validDeps.maxOfOrNull { depthOf(it) } ?: 0)
            }
            visiting.remove(key)
            memoDepth[key] = d
            return d
        }

        val grouped = tasks.groupBy { depthOf(it.taskKey) }.toSortedMap()
        return grouped.values.map { layer -> layer.sortedBy { it.orderIndex } }
    }

    /**
     * Dynamically constructs remediation DAG tasks from `critical` or `high` zero-context adversarial findings.
     */
    fun buildRemediationTasks(
        round: Int,
        findings: List<AdversarialFinding>,
        existingTasks: List<RunTask>
    ): List<PlannedTaskSpec> {
        val blocking = findings.filter {
            val sev = it.severity.lowercase()
            sev == "critical" || sev == "high"
        }
        if (blocking.isEmpty()) return emptyList()

        val completedUpstream = existingTasks
            .filter { it.status == "completed" }
            .map { it.taskKey }
            .takeLast(6)

        // Group findings by target file so parallel worktrees don't collide on the same file
        val groupedByFile = blocking.groupBy { it.file.trim().ifBlank { "workspace" } }
        return groupedByFile.entries.take(4).mapIndexed { index, (file, items) ->
            val key = "remediate_r${round}_${index + 1}"
            val bulletSummary = items.joinToString("\n") { f ->
                "- [${f.severity.uppercase()}] ${f.file}:${f.line} — ${f.issue} | Required fix: ${f.fix}"
            }
            PlannedTaskSpec(
                taskKey = key,
                title = "Remediate review findings in $file (Round $round)",
                description = "Resolve all Principal Adversarial Code Review findings for `$file`:\n$bulletSummary",
                verificationSpec = "Zero static diagnostics warnings and full resolution of cited review issues in $file",
                dependsOn = completedUpstream
            )
        }
    }
}
