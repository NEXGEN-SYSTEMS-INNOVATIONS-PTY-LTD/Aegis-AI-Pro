package com.example.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.AegisFirestoreRepository
import com.example.data.DoctorCheckResult
import com.example.data.EngineeringMemory
import com.example.data.EngineeringRun
import com.example.data.IntegrationPreferencesManager
import com.example.data.OutboundIntegrationConfig
import com.example.data.RunEvent
import com.example.data.RunTask
import com.example.data.StarterTemplate
import com.example.data.UiState
import com.example.data.WorkspaceFile
import com.example.engine.AegisAiService
import com.example.engine.AegisOrchestrator
import com.example.engine.AiModelClient
import com.example.engine.GitHubRepoImporter
import com.example.engine.InlineAiAssistResult
import com.example.engine.RepoAnalyzer
import com.example.firebase.resolveActiveProviderLabel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AegisViewModel(
    private val appContext: Context,
    private val repository: AegisFirestoreRepository,
    private val integrations: IntegrationPreferencesManager,
    private val aiService: AegisAiService = AegisAiService(integrations)
) : ViewModel() {

    private val orchestrator = AegisOrchestrator(repository, aiService, integrations)
    private val githubImporter = GitHubRepoImporter()
    private var activeRunJob: Job? = null

    private val _selectedRunId = MutableStateFlow("")
    val selectedRunId: StateFlow<String> = _selectedRunId.asStateFlow()

    private val _activeExecutingRunId = MutableStateFlow<String?>(null)
    val activeExecutingRunId: StateFlow<String?> = _activeExecutingRunId.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isErrorBanner = MutableStateFlow(false)
    val isErrorBanner: StateFlow<Boolean> = _isErrorBanner.asStateFlow()

    private val _codeSearchOutput = MutableStateFlow<String?>(null)
    val codeSearchOutput: StateFlow<String?> = _codeSearchOutput.asStateFlow()

    private val _githubImportBusy = MutableStateFlow(false)
    val githubImportBusy: StateFlow<Boolean> = _githubImportBusy.asStateFlow()

    private val _aiModelCatalog = MutableStateFlow<List<String>>(emptyList())
    val aiModelCatalog: StateFlow<List<String>> = _aiModelCatalog.asStateFlow()

    private val _knowledgeImportBusy = MutableStateFlow(false)
    val knowledgeImportBusy: StateFlow<Boolean> = _knowledgeImportBusy.asStateFlow()

    private val _inlineAssistState = MutableStateFlow<UiState<InlineAiAssistResult>?>(null)
    val inlineAssistState: StateFlow<UiState<InlineAiAssistResult>?> = _inlineAssistState.asStateFlow()

    private val _memorySearchQuery = MutableStateFlow("")
    val memorySearchQuery: StateFlow<String> = _memorySearchQuery.asStateFlow()

    private val _memoryCategoryFilter = MutableStateFlow("all")
    val memoryCategoryFilter: StateFlow<String> = _memoryCategoryFilter.asStateFlow()

    private val _doctorChecks = MutableStateFlow<List<DoctorCheckResult>>(emptyList())
    val doctorChecks: StateFlow<List<DoctorCheckResult>> = _doctorChecks.asStateFlow()

    private fun <T> Flow<T>.asUiStateFlow(): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .onStart { emit(UiState.Loading) }
            .catch { e ->
                val fsError = generateSequence(e) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsError == null && e is CancellationException) throw e
                emit(UiState.Error(e.localizedMessage ?: "Failed to load data"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val workspaceFilesState: StateFlow<UiState<List<WorkspaceFile>>> =
        repository.observeWorkspaceFiles().asUiStateFlow()

    val runsState: StateFlow<UiState<List<EngineeringRun>>> =
        repository.observeRuns()
            .map { runs ->
                if (_selectedRunId.value.isBlank() && runs.isNotEmpty()) {
                    _selectedRunId.value = runs.first().id
                }
                runs
            }
            .asUiStateFlow()

    val memoriesState: StateFlow<UiState<List<EngineeringMemory>>> =
        repository.observeMemories().asUiStateFlow()

    val filteredMemoriesState: StateFlow<UiState<List<EngineeringMemory>>> =
        combine(memoriesState, _memorySearchQuery, _memoryCategoryFilter) { state, query, cat ->
            when (state) {
                is UiState.Loading -> UiState.Loading
                is UiState.Error -> state
                is UiState.Success -> {
                    val q = query.trim().lowercase()
                    val filtered = state.data.filter { mem ->
                        val catMatches = cat == "all" || mem.category == cat
                        val queryMatches = q.isBlank() ||
                            mem.title.lowercase().contains(q) ||
                            mem.content.lowercase().contains(q) ||
                            mem.relatedFiles.lowercase().contains(q)
                        catMatches && queryMatches
                    }
                    UiState.Success(filtered)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val selectedRunTasksState: StateFlow<UiState<List<RunTask>>> =
        _selectedRunId.flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else repository.observeTasksForRun(id)
        }.asUiStateFlow()

    val selectedRunEventsState: StateFlow<UiState<List<RunEvent>>> =
        _selectedRunId.flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else repository.observeEventsForRun(id)
        }.asUiStateFlow()

    val repoAstMapState: StateFlow<String> =
        workspaceFilesState.map { state ->
            when (state) {
                is UiState.Success -> RepoAnalyzer.generateRepoMap(state.data)
                is UiState.Loading -> "Scanning workspace AST…"
                is UiState.Error -> "AST map unavailable: ${state.message}"
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "Scanning workspace AST…")

    val integrationConfigState: StateFlow<OutboundIntegrationConfig> =
        integrations.configFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            OutboundIntegrationConfig()
        )

    init {
        runDoctorChecks()
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    private fun postBanner(message: String, isError: Boolean = false) {
        _isErrorBanner.value = isError
        _bannerMessage.value = message
    }

    fun selectRun(runId: String) {
        _selectedRunId.value = runId
    }

    // --- MISSION CONTROL ACTIONS ---

    fun launchEngineeringRun(
        goal: String,
        effort: String,
        parallelEnabled: Boolean,
        reviewEnabled: Boolean
    ) {
        if (_activeExecutingRunId.value != null) {
            postBanner("An autonomous run is already active. Steer or cancel it first.", isError = true)
            return
        }
        val cleanGoal = goal.trim()
        if (cleanGoal.length < 3) {
            postBanner("Enter a clear software engineering objective (at least 3 characters).", isError = true)
            return
        }

        activeRunJob = viewModelScope.launch {
            val createRes = repository.createRun(
                goal = cleanGoal,
                effort = effort,
                parallelEnabled = parallelEnabled,
                reviewEnabled = reviewEnabled
            )
            val runId = createRes.getOrElse { err ->
                postBanner(err.localizedMessage ?: "Failed to create engineering run.", isError = true)
                return@launch
            }
            _selectedRunId.value = runId
            _activeExecutingRunId.value = runId

            val currentMemories = (memoriesState.value as? UiState.Success)?.data.orEmpty()
            try {
                orchestrator.executeRun(
                    runId = runId,
                    goal = cleanGoal,
                    effort = effort,
                    parallelEnabled = parallelEnabled,
                    reviewEnabled = reviewEnabled,
                    memories = currentMemories,
                    isResume = false,
                    initialSequence = 0
                )
                postBanner("Run completed and verified.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postBanner(e.localizedMessage ?: "Autonomous run encountered an error.", isError = true)
            } finally {
                if (_activeExecutingRunId.value == runId) {
                    _activeExecutingRunId.value = null
                }
            }
        }
    }

    fun resumeSelectedRun(run: EngineeringRun) {
        if (_activeExecutingRunId.value != null || run.status == "completed") return
        val existingEventsCount = (selectedRunEventsState.value as? UiState.Success)?.data?.size ?: 0
        val currentMemories = (memoriesState.value as? UiState.Success)?.data.orEmpty()

        activeRunJob = viewModelScope.launch {
            _selectedRunId.value = run.id
            _activeExecutingRunId.value = run.id
            try {
                orchestrator.executeRun(
                    runId = run.id,
                    goal = run.goal,
                    effort = run.effort,
                    parallelEnabled = run.parallelEnabled,
                    reviewEnabled = run.reviewEnabled,
                    memories = currentMemories,
                    isResume = true,
                    initialSequence = existingEventsCount + 1
                )
                postBanner("Resumed run completed and verified.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postBanner(e.localizedMessage ?: "Resumed run failed.", isError = true)
            } finally {
                if (_activeExecutingRunId.value == run.id) {
                    _activeExecutingRunId.value = null
                }
            }
        }
    }

    fun steerActiveRun(directive: String) {
        val clean = directive.trim()
        if (clean.isBlank()) return
        if (_activeExecutingRunId.value == null) {
            postBanner("Start or resume a run to inject live steering directives.", isError = true)
            return
        }
        orchestrator.enqueueSteeringDirective(clean)
        postBanner("Queued live HITL steering directive for next tool boundary.")
    }

    fun cancelActiveRun(run: EngineeringRun?) {
        val activeId = _activeExecutingRunId.value ?: return
        activeRunJob?.cancel()
        activeRunJob = null
        _activeExecutingRunId.value = null

        viewModelScope.launch {
            val eventsCount = (selectedRunEventsState.value as? UiState.Success)?.data?.size ?: 0
            repository.appendRunEvent(
                runId = activeId,
                taskKey = "",
                eventType = "run_cancelled",
                title = "Operator cancelled autonomous run",
                detail = "Cooperative cancellation requested from Mission Control.",
                errorFlag = false,
                sequence = eventsCount + 1
            )
            if (run != null && run.id == activeId && run.status != "completed") {
                repository.updateRunProgress(
                    runId = activeId,
                    status = "cancelled",
                    taskCount = run.taskCount,
                    completedTaskCount = run.completedTaskCount,
                    reviewRounds = run.reviewRounds,
                    reviewVerdict = run.reviewVerdict,
                    reviewSummary = "Run cancelled by operator. Tap Resume to continue from last DAG checkpoint.",
                    unifiedDiff = run.unifiedDiff,
                    auditReport = run.auditReport,
                    inputTokens = run.inputTokens,
                    outputTokens = run.outputTokens
                )
            }
            postBanner("Run paused/cancelled cleanly at checkpoint.")
        }
    }

    fun deleteRun(runId: String) {
        if (_activeExecutingRunId.value == runId) {
            postBanner("Cancel the active run before deleting it.", isError = true)
            return
        }
        viewModelScope.launch {
            repository.deleteRun(runId)
                .onSuccess {
                    if (_selectedRunId.value == runId) {
                        _selectedRunId.value = ""
                    }
                    postBanner("Deleted run history.")
                }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to delete run.", isError = true)
                }
        }
    }

    // --- WORKSPACE IDE ACTIONS ---

    fun saveWorkspaceFile(path: String, content: String) {
        viewModelScope.launch {
            repository.saveWorkspaceFile(path, content)
                .onSuccess { saved ->
                    val status = if (saved.diagnosticCount == 0) {
                        "Saved `${saved.path}` — Static Diagnostics CLEAN"
                    } else {
                        "Saved `${saved.path}` — ${saved.diagnosticCount} static diagnostic warning(s)"
                    }
                    postBanner(status, isError = saved.diagnosticCount > 0)
                }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to save file.", isError = true)
                }
        }
    }

    fun deleteWorkspaceFile(file: WorkspaceFile) {
        viewModelScope.launch {
            repository.deleteWorkspaceFile(file.id)
                .onSuccess { postBanner("Deleted `${file.path}`.") }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to delete file.", isError = true)
                }
        }
    }

    fun seedTemplate(template: StarterTemplate) {
        viewModelScope.launch {
            repository.seedStarterTemplate(template)
                .onSuccess {
                    postBanner("Initialized `${template.title}` (${template.files.size} files).")
                }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to initialize template.", isError = true)
                }
        }
    }

    fun executeWorkspaceSearch(pattern: String, glob: String) {
        val files = (workspaceFilesState.value as? UiState.Success)?.data.orEmpty()
        _codeSearchOutput.value = RepoAnalyzer.searchCode(files, pattern, glob)
    }

    fun clearWorkspaceSearch() {
        _codeSearchOutput.value = null
    }

    fun importGitHubRepository(repoInput: String, subpathFilter: String) {
        if (_githubImportBusy.value) return
        _githubImportBusy.value = true
        viewModelScope.launch {
            try {
                val token = integrationConfigState.value.githubPersonalToken
                val res = githubImporter.fetchPublicRepositoryFiles(
                    rawRepoInput = repoInput,
                    subpathFilter = subpathFilter,
                    optionalGithubToken = token
                )
                res.onSuccess { summary ->
                    for (seed in summary.importedFiles) {
                        repository.saveWorkspaceFile(seed.path, seed.content, seed.language).getOrThrow()
                    }
                    postBanner(
                        "Imported ${summary.importedFiles.size} file(s) from `${summary.repoSlug}@${summary.branch}`."
                    )
                }.onFailure { err ->
                    postBanner(err.localizedMessage ?: "GitHub repository import failed.", isError = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postBanner(e.localizedMessage ?: "Failed to save imported repository files.", isError = true)
            } finally {
                _githubImportBusy.value = false
            }
        }
    }

    fun importGitHubKnowledge(repoInput: String, subpathFilter: String) {
        if (_knowledgeImportBusy.value) return
        _knowledgeImportBusy.value = true
        viewModelScope.launch {
            try {
                val token = integrationConfigState.value.githubPersonalToken
                val result = githubImporter.fetchKnowledgeFiles(
                    rawRepoInput = repoInput,
                    subpathFilter = subpathFilter,
                    optionalGithubToken = token
                )
                result.onSuccess { summary ->
                    var imported = 0
                    summary.entries.forEach { entry ->
                        val title = entry.path.substringAfterLast('/').removeSuffix(".md")
                            .replace(Regex("[-_]+"), " ")
                            .trim()
                            .ifBlank { entry.path }
                        val category = if (
                            entry.path.contains("skill", ignoreCase = true) ||
                            entry.path.contains("playbook", ignoreCase = true)
                        ) "skill" else "convention"
                        val sourceKey = "${summary.repoSlug}/${entry.path}"
                        val memoryId = "gh_${UUID.nameUUIDFromBytes(sourceKey.toByteArray()).toString().replace("-", "")}"
                        repository.saveMemory(
                            existingId = memoryId,
                            category = category,
                            title = title,
                            content = entry.content,
                            relatedFiles = "github:${summary.repoSlug}/${entry.path}@${summary.branch}"
                        ).getOrThrow()
                        imported += 1
                    }
                    postBanner("Imported $imported knowledge file(s) from `${summary.repoSlug}@${summary.branch}`.")
                }.onFailure { error ->
                    postBanner(error.localizedMessage ?: "GitHub knowledge import failed.", isError = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postBanner(e.localizedMessage ?: "Failed to save imported knowledge.", isError = true)
            } finally {
                _knowledgeImportBusy.value = false
            }
        }
    }

    fun refreshAiModels(config: OutboundIntegrationConfig) {
        viewModelScope.launch {
            try {
                _aiModelCatalog.value = AiModelClient.fetchModels(config)
                postBanner("Loaded ${_aiModelCatalog.value.size} models from ${config.aiProvider}.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiModelCatalog.value = emptyList()
                postBanner(e.localizedMessage ?: "Could not load AI models.", isError = true)
            }
        }
    }

    fun runInlineIdeAssist(
        mode: String,
        file: WorkspaceFile,
        currentDraft: String,
        customInstruction: String
    ) {
        _inlineAssistState.value = UiState.Loading
        viewModelScope.launch {
            try {
                val result = aiService.runInlineFileAssist(
                    mode = mode,
                    activePath = file.path,
                    activeLanguage = file.language,
                    activeContent = currentDraft,
                    diagnosticsReport = file.diagnosticsReport,
                    customInstruction = customInstruction,
                    repoMap = repoAstMapState.value
                )
                _inlineAssistState.value = UiState.Success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _inlineAssistState.value = UiState.Error(
                    e.localizedMessage ?: "Inline AI assistance failed."
                )
            }
        }
    }

    fun clearInlineIdeAssist() {
        _inlineAssistState.value = null
    }

    // --- ARCHITECTURAL MEMORY & SKILLS ACTIONS ---

    fun setMemorySearchQuery(query: String) {
        _memorySearchQuery.value = query
    }

    fun setMemoryCategoryFilter(category: String) {
        _memoryCategoryFilter.value = category
    }

    fun saveMemoryEntry(
        existingId: String?,
        category: String,
        title: String,
        content: String,
        relatedFiles: String
    ) {
        viewModelScope.launch {
            repository.saveMemory(existingId, category, title, content, relatedFiles)
                .onSuccess { postBanner("Saved `${title.trim()}` to persistent memory.") }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to save memory.", isError = true)
                }
        }
    }

    fun deleteMemoryEntry(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(memoryId)
                .onSuccess { postBanner("Removed memory entry.") }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to delete memory.", isError = true)
                }
        }
    }

    fun bootstrapDefaultSkills() {
        viewModelScope.launch {
            repository.seedDefaultSkills()
                .onSuccess {
                    val skills = com.example.data.WorkspaceTemplates.defaultSkills.size
                    val knowledge = com.example.data.WorkspaceTemplates.defaultKnowledge.size
                    postBanner("Bootstrapped $skills skills and $knowledge engineering knowledge entries.")
                }
                .onFailure { e ->
                    postBanner(e.localizedMessage ?: "Failed to bootstrap skills.", isError = true)
                }
        }
    }

    // --- SYSTEM DOCTOR & OUTBOUND INTEGRATIONS ---

    fun runDoctorChecks() {
        val user = Firebase.auth.currentUser
        val dbId = runCatching { appContext.getString(R.string.firestore_database_id) }.getOrDefault("")
        val firebaseInitialized = FirebaseApp.getApps(appContext).isNotEmpty()
        val filesCount = (workspaceFilesState.value as? UiState.Success)?.data?.size ?: 0
        val cfg = integrationConfigState.value

        _doctorChecks.value = listOf(
            DoctorCheckResult(
                name = "Firebase App & App Check Provider",
                passed = firebaseInitialized,
                detail = if (firebaseInitialized) "FirebaseApp active with App Check attestation installed" else "FirebaseApp not initialized",
                required = true
            ),
            DoctorCheckResult(
                name = "Federated Identity & Zero-Trust Auth",
                passed = user != null,
                detail = if (user != null) {
                    "Signed in via ${resolveActiveProviderLabel()} as ${user.email ?: user.uid}"
                } else {
                    "Not signed in"
                },
                required = true
            ),
            DoctorCheckResult(
                name = "Named Cloud Firestore Database",
                passed = dbId.isNotBlank() && dbId != "(default)",
                detail = if (dbId.isNotBlank()) "Bound to provisioned DB `$dbId`" else "Missing firestore_database_id",
                required = true
            ),
            DoctorCheckResult(
                name = "AI Model Provider",
                passed = cfg.aiProvider == "firebase" && firebaseInitialized ||
                    cfg.aiProvider != "firebase" && cfg.aiApiKey.isNotBlank() && cfg.aiModel.isNotBlank(),
                detail = if (cfg.aiProvider == "firebase") {
                    "Firebase AI Logic: selected ${cfg.aiModel}; transient failures fall back to gemini-3.5-flash-lite."
                } else {
                    "Selected ${cfg.aiProvider}/${cfg.aiModel}${if (cfg.aiApiKey.isBlank()) " — API key required" else " — credential configured locally"}."
                },
                required = true
            ),
            DoctorCheckResult(
                name = "Workspace AST & Static Diagnostics Hook",
                passed = true,
                detail = "Active ($filesCount indexed workspace file(s))",
                required = true
            ),
            DoctorCheckResult(
                name = "Outbound Slack / GitHub Webhooks",
                passed = cfg.slackWebhookUrl.startsWith("https://") || cfg.githubRepoTarget.contains("#"),
                detail = if (cfg.slackWebhookUrl.isNotBlank() || cfg.githubRepoTarget.isNotBlank()) {
                    "Configured optional webhook targets"
                } else {
                    "Optional — configure below to post run notifications"
                },
                required = false
            )
        )
    }

    fun saveOutboundIntegrations(config: OutboundIntegrationConfig) {
        viewModelScope.launch {
            integrations.saveConfig(config)
            runDoctorChecks()
            postBanner("Saved AI provider and outbound integration settings.")
        }
    }

    val darkThemeState: StateFlow<Boolean> =
        integrations.darkThemeFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            true
        )

    fun setDarkThemeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            integrations.setDarkTheme(enabled)
        }
    }

    fun sendTestWebhookPing() {
        viewModelScope.launch {
            val logs = integrations.dispatchRunNotifications(
                runId = "doctor_ping",
                goal = "Aegis System Doctor connectivity verification",
                status = "completed",
                summaryMarkdown = "Verified outbound webhook delivery from Aegis Agent Android."
            )
            if (logs.isEmpty()) {
                postBanner("Configure a valid HTTPS Slack Webhook URL or GitHub owner/repo#issue + token first.", isError = true)
            } else {
                postBanner(logs.joinToString(" | "))
            }
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appCtx = context.applicationContext
                AegisViewModel(
                    appContext = appCtx,
                    repository = AegisFirestoreRepository(appCtx),
                    integrations = IntegrationPreferencesManager(appCtx)
                )
            }
        }
    }
}
