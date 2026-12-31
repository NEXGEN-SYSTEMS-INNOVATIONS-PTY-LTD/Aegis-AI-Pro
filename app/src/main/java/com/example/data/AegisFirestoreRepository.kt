package com.example.data

import android.content.Context
import com.example.R
import com.example.engine.RepoAnalyzer
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AegisFirestoreRepository(private val db: FirebaseFirestore) {

    // CRITICAL: Always initialize using provisioned named database ID (never parameterless default)
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in before accessing Firestore.")
    }

    companion object {
        private val VALID_LANGUAGES = setOf(
            "python", "typescript", "kotlin", "rust", "go", "markdown", "json", "toml"
        )
        private val VALID_RUN_STATUSES = setOf(
            "planning", "running", "reviewing", "completed", "failed", "cancelled"
        )
        private val VALID_EFFORTS = setOf("low", "medium", "high", "max")
        private val VALID_VERDICTS = setOf("pending", "approve", "request_changes", "skipped")
        private val VALID_TASK_STATUSES = setOf(
            "pending", "in_progress", "verifying", "completed", "failed"
        )
        private val VALID_EVENT_TYPES = setOf(
            "run_started", "thinking", "tool_call", "tool_result", "dag_updated",
            "worktree", "diagnostics", "steering_applied", "adversarial_review",
            "task_completed", "task_failed", "run_finished", "run_cancelled"
        )
        private val VALID_MEMORY_CATEGORIES = setOf(
            "architecture", "root_cause", "invariant", "convention", "skill"
        )

        fun normalizeSafePath(rawPath: String): String {
            val cleaned = rawPath.trim()
                .replace('\\', '/')
                .trimStart('/')
                .replace(Regex("/+"), "/")
            require(cleaned.isNotBlank() && cleaned.length <= 260) {
                "File path must be between 1 and 260 characters."
            }
            require(!cleaned.contains("..")) {
                "Path traversal ('..') is blocked by workspace sandbox policy."
            }
            return cleaned
        }

        fun pathToDocId(safePath: String): String {
            val slug = safePath.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            return if (slug.length <= 120) slug else {
                val hash = safePath.hashCode().toUInt().toString(16)
                "${slug.take(105)}_$hash"
            }
        }

        fun inferLanguage(safePath: String): String {
            val lower = safePath.lowercase()
            return when {
                lower.endsWith(".py") -> "python"
                lower.endsWith(".ts") || lower.endsWith(".tsx") || lower.endsWith(".js") -> "typescript"
                lower.endsWith(".kt") || lower.endsWith(".kts") -> "kotlin"
                lower.endsWith(".rs") -> "rust"
                lower.endsWith(".go") -> "go"
                lower.endsWith(".json") -> "json"
                lower.endsWith(".toml") -> "toml"
                else -> "markdown"
            }
        }

        fun newValidId(prefix: String): String {
            val cleanPrefix = prefix.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(24)
            val uidPart = UUID.randomUUID().toString().replace("-", "").take(12)
            return "${cleanPrefix}_${System.currentTimeMillis()}_$uidPart"
        }
    }

    // --- REAL-TIME SNAPSHOT FLOWS ---

    fun observeWorkspaceFiles(): Flow<List<WorkspaceFile>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/workspace_files"
        emitAll(
            db.collection("users").document(uid).collection("workspace_files")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        WorkspaceFile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.path }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeRuns(): Flow<List<EngineeringRun>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/runs"
        emitAll(
            db.collection("users").document(uid).collection("runs")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        EngineeringRun::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeTasksForRun(runId: String): Flow<List<RunTask>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/run_tasks"
        if (runId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        emitAll(
            db.collection("users").document(uid).collection("run_tasks")
                .whereEqualTo("runId", runId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        RunTask::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.orderIndex }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeEventsForRun(runId: String): Flow<List<RunEvent>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/run_events"
        if (runId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        emitAll(
            db.collection("users").document(uid).collection("run_events")
                .whereEqualTo("runId", runId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        RunEvent::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.sequence }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMemories(): Flow<List<EngineeringMemory>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/memories"
        emitAll(
            db.collection("users").document(uid).collection("memories")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        EngineeringMemory::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val toLog = fsError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    // --- ONE-SHOT SNAPSHOT READERS FOR AGENT RUNTIME ---

    suspend fun fetchWorkspaceFilesSnapshot(): Result<List<WorkspaceFile>> {
        var colPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/workspace_files"
        return try {
            val uid = requireUserId()
            colPath = "users/$uid/workspace_files"
            val snap = db.collection("users").document(uid).collection("workspace_files")
                .get()
                .await()
            val files = snap.toObjects(
                WorkspaceFile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedBy { it.path }
            Result.success(files)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, colPath)
            Result.failure(e)
        }
    }

    suspend fun fetchRunTasksSnapshot(runId: String): Result<List<RunTask>> {
        var colPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/run_tasks"
        return try {
            val uid = requireUserId()
            colPath = "users/$uid/run_tasks"
            val snap = db.collection("users").document(uid).collection("run_tasks")
                .whereEqualTo("runId", runId)
                .get()
                .await()
            val tasks = snap.toObjects(
                RunTask::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedBy { it.orderIndex }
            Result.success(tasks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, colPath)
            Result.failure(e)
        }
    }

    // --- CRASH-SAFE MUTATIONS (1:1 WITH FIRESTORE.RULES) ---

    suspend fun saveWorkspaceFile(
        rawPath: String,
        content: String,
        explicitLanguage: String? = null
    ): Result<WorkspaceFile> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/workspace_files"
        return try {
            val uid = requireUserId()
            val safePath = normalizeSafePath(rawPath)
            val lang = explicitLanguage?.takeIf { it in VALID_LANGUAGES } ?: inferLanguage(safePath)
            val trimmedContent = content.take(120_000)
            val diag = RepoAnalyzer.runStaticDiagnostics(safePath, lang, trimmedContent)
            val diagReport = diag.report.take(8_000)
            val diagCount = diag.warningCount.coerceIn(0, 1_000)

            val docId = pathToDocId(safePath)
            val docRef = db.collection("users").document(uid)
                .collection("workspace_files").document(docId)
            docPath = docRef.path

            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "path" to safePath,
                        "language" to lang,
                        "content" to trimmedContent,
                        "diagnosticsReport" to diagReport,
                        "diagnosticCount" to diagCount,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "path" to safePath,
                        "language" to lang,
                        "content" to trimmedContent,
                        "diagnosticsReport" to diagReport,
                        "diagnosticCount" to diagCount,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(
                WorkspaceFile(
                    id = docId,
                    userId = uid,
                    path = safePath,
                    language = lang,
                    content = trimmedContent,
                    diagnosticsReport = diagReport,
                    diagnosticCount = diagCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteWorkspaceFile(fileId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/workspace_files/$fileId"
        return try {
            val uid = requireUserId()
            require(fileId.isNotBlank()) { "File ID must not be blank." }
            val docRef = db.collection("users").document(uid)
                .collection("workspace_files").document(fileId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun seedStarterTemplate(template: StarterTemplate): Result<Unit> {
        return try {
            for (seed in template.files) {
                saveWorkspaceFile(seed.path, seed.content, seed.language).getOrThrow()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun seedDefaultSkills(): Result<Unit> {
        return try {
            for ((cat, title, body) in WorkspaceTemplates.defaultSkills) {
                saveMemory(
                    existingId = "skill_$title",
                    category = cat,
                    title = title,
                    content = body,
                    relatedFiles = ".aegis/skills/$title.md"
                ).getOrThrow()
            }
            for ((category, title, body) in WorkspaceTemplates.defaultKnowledge) {
                saveMemory(
                    existingId = "knowledge_$title",
                    category = category,
                    title = title,
                    content = body,
                    relatedFiles = ".aegis/knowledge/$title.md"
                ).getOrThrow()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createRun(
        goal: String,
        effort: String,
        parallelEnabled: Boolean,
        reviewEnabled: Boolean
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/runs"
        return try {
            val uid = requireUserId()
            val cleanGoal = goal.trim().take(4_000)
            require(cleanGoal.length >= 3) { "Engineering goal must be at least 3 characters." }
            val safeEffort = if (effort in VALID_EFFORTS) effort else "high"
            val runId = newValidId("run")
            val docRef = db.collection("users").document(uid).collection("runs").document(runId)
            docPath = docRef.path

            docRef.set(
                mapOf(
                    "userId" to uid,
                    "goal" to cleanGoal,
                    "status" to "planning",
                    "effort" to safeEffort,
                    "parallelEnabled" to parallelEnabled,
                    "reviewEnabled" to reviewEnabled,
                    "taskCount" to 0,
                    "completedTaskCount" to 0,
                    "reviewRounds" to 0,
                    "reviewVerdict" to "pending",
                    "reviewSummary" to "",
                    "unifiedDiff" to "",
                    "auditReport" to "",
                    "inputTokens" to 0,
                    "outputTokens" to 0,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(runId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateRunProgress(
        runId: String,
        status: String,
        taskCount: Int,
        completedTaskCount: Int,
        reviewRounds: Int,
        reviewVerdict: String,
        reviewSummary: String,
        unifiedDiff: String,
        auditReport: String,
        inputTokens: Int,
        outputTokens: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/runs/$runId"
        return try {
            val uid = requireUserId()
            val safeStatus = if (status in VALID_RUN_STATUSES) status else "running"
            val safeVerdict = if (reviewVerdict in VALID_VERDICTS) reviewVerdict else "pending"
            val docRef = db.collection("users").document(uid).collection("runs").document(runId)
            docPath = docRef.path

            docRef.update(
                mapOf(
                    "status" to safeStatus,
                    "taskCount" to taskCount.coerceIn(0, 50),
                    "completedTaskCount" to completedTaskCount.coerceIn(0, 50),
                    "reviewRounds" to reviewRounds.coerceIn(0, 10),
                    "reviewVerdict" to safeVerdict,
                    "reviewSummary" to reviewSummary.take(8_000),
                    "unifiedDiff" to unifiedDiff.take(150_000),
                    "auditReport" to auditReport.take(150_000),
                    "inputTokens" to inputTokens.coerceAtLeast(0),
                    "outputTokens" to outputTokens.coerceAtLeast(0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createRunTask(
        runId: String,
        taskKey: String,
        title: String,
        description: String,
        verificationSpec: String,
        dependsOn: List<String>,
        worktreeBranch: String,
        modelTier: String,
        orderIndex: Int
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/run_tasks"
        return try {
            val uid = requireUserId()
            val safeKey = taskKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(64).ifBlank { "task_$orderIndex" }
            val docId = "${runId}__$safeKey".take(126)
            val docRef = db.collection("users").document(uid).collection("run_tasks").document(docId)
            docPath = docRef.path

            val safeDeps = dependsOn
                .map { it.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(64) }
                .filter { it.isNotBlank() }
                .take(15)

            docRef.set(
                mapOf(
                    "userId" to uid,
                    "runId" to runId,
                    "taskKey" to safeKey,
                    "title" to title.trim().ifBlank { safeKey }.take(300),
                    "description" to description.trim().ifBlank { title.ifBlank { safeKey } }.take(6_000),
                    "verificationSpec" to verificationSpec.take(1_000),
                    "dependsOn" to safeDeps,
                    "status" to "pending",
                    "attempts" to 0,
                    "worktreeBranch" to worktreeBranch.take(160),
                    "modelTier" to modelTier.take(80),
                    "summary" to "",
                    "lastError" to "",
                    "orderIndex" to orderIndex.coerceIn(0, 200),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateRunTask(
        taskDocId: String,
        status: String,
        attempts: Int,
        worktreeBranch: String,
        modelTier: String,
        summary: String,
        lastError: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/run_tasks/$taskDocId"
        return try {
            val uid = requireUserId()
            val safeStatus = if (status in VALID_TASK_STATUSES) status else "pending"
            val docRef = db.collection("users").document(uid).collection("run_tasks").document(taskDocId)
            docPath = docRef.path

            docRef.update(
                mapOf(
                    "status" to safeStatus,
                    "attempts" to attempts.coerceIn(0, 10),
                    "worktreeBranch" to worktreeBranch.take(160),
                    "modelTier" to modelTier.take(80),
                    "summary" to summary.take(4_000),
                    "lastError" to lastError.take(6_000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun appendRunEvent(
        runId: String,
        taskKey: String,
        eventType: String,
        title: String,
        detail: String,
        errorFlag: Boolean,
        sequence: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/run_events"
        return try {
            val uid = requireUserId()
            val safeType = if (eventType in VALID_EVENT_TYPES) eventType else "tool_result"
            val eventId = newValidId("evt_${sequence.coerceAtLeast(0)}")
            val docRef = db.collection("users").document(uid).collection("run_events").document(eventId)
            docPath = docRef.path

            docRef.set(
                mapOf(
                    "userId" to uid,
                    "runId" to runId,
                    "taskKey" to taskKey.take(64),
                    "eventType" to safeType,
                    "title" to title.trim().ifBlank { safeType }.take(300),
                    "detail" to detail.take(16_000),
                    "errorFlag" to errorFlag,
                    "sequence" to sequence.coerceAtLeast(0),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveMemory(
        existingId: String? = null,
        category: String,
        title: String,
        content: String,
        relatedFiles: String
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            val uid = requireUserId()
            val safeCat = if (category in VALID_MEMORY_CATEGORIES) category else "architecture"
            val cleanTitle = title.trim().take(200)
            val cleanContent = content.trim().take(20_000)
            require(cleanTitle.isNotBlank() && cleanContent.isNotBlank()) {
                "Memory title and content must not be empty."
            }

            val docId = existingId
                ?.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                ?.take(120)
                ?.takeIf { it.isNotBlank() }
                ?: newValidId("mem")

            val docRef = db.collection("users").document(uid).collection("memories").document(docId)
            docPath = docRef.path

            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "category" to safeCat,
                        "title" to cleanTitle,
                        "content" to cleanContent,
                        "relatedFiles" to relatedFiles.trim().take(1_000),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "category" to safeCat,
                        "title" to cleanTitle,
                        "content" to cleanContent,
                        "relatedFiles" to relatedFiles.trim().take(1_000),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(memoryId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteRun(runId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/runs/$runId"
        return try {
            val uid = requireUserId()
            require(runId.isNotBlank()) { "Run ID must not be blank." }
            val userDoc = db.collection("users").document(uid)

            val tasksSnap = userDoc.collection("run_tasks").whereEqualTo("runId", runId).get().await()
            for (doc in tasksSnap.documents) {
                doc.reference.delete().await()
            }
            val eventsSnap = userDoc.collection("run_events").whereEqualTo("runId", runId).get().await()
            for (doc in eventsSnap.documents) {
                doc.reference.delete().await()
            }
            val runRef = userDoc.collection("runs").document(runId)
            docPath = runRef.path
            runRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
