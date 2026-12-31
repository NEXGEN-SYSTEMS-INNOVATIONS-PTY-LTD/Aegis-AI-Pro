package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.firebase.signOutGoogle
import com.example.ui.screens.MemorySkillsScreen
import com.example.ui.screens.MissionControlScreen
import com.example.ui.screens.SystemDoctorScreen
import com.example.ui.screens.WorkspaceIdeScreen
import com.example.viewmodel.AegisViewModel

private data class NavDest(
    val labelRes: Int,
    val icon: ImageVector,
    val tag: String
)

private val AEGIS_DESTINATIONS = listOf(
    NavDest(R.string.nav_mission_control, Icons.Default.AccountTree, "nav_tab_mission"),
    NavDest(R.string.nav_workspace_ide, Icons.Default.Code, "nav_tab_workspace"),
    NavDest(R.string.nav_memory_skills, Icons.Default.Psychology, "nav_tab_memory"),
    NavDest(R.string.nav_system_doctor, Icons.Default.HealthAndSafety, "nav_tab_system")
)

@Composable
fun AegisAppShell(
    currentUserId: String,
    currentUserEmail: String,
    credentialManager: CredentialManager
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val vm: AegisViewModel = viewModel(
        key = currentUserId,
        factory = AegisViewModel.factory(context)
    )

    val runsState by vm.runsState.collectAsStateWithLifecycle()
    val selectedRunId by vm.selectedRunId.collectAsStateWithLifecycle()
    val activeExecutingRunId by vm.activeExecutingRunId.collectAsStateWithLifecycle()
    val tasksState by vm.selectedRunTasksState.collectAsStateWithLifecycle()
    val eventsState by vm.selectedRunEventsState.collectAsStateWithLifecycle()
    val workspaceFilesState by vm.workspaceFilesState.collectAsStateWithLifecycle()
    val repoAstMap by vm.repoAstMapState.collectAsStateWithLifecycle()
    val codeSearchOutput by vm.codeSearchOutput.collectAsStateWithLifecycle()
    val githubImportBusy by vm.githubImportBusy.collectAsStateWithLifecycle()
    val knowledgeImportBusy by vm.knowledgeImportBusy.collectAsStateWithLifecycle()
    val aiModelCatalog by vm.aiModelCatalog.collectAsStateWithLifecycle()
    val inlineAssistState by vm.inlineAssistState.collectAsStateWithLifecycle()
    val filteredMemoriesState by vm.filteredMemoriesState.collectAsStateWithLifecycle()
    val memoryQuery by vm.memorySearchQuery.collectAsStateWithLifecycle()
    val memoryCategory by vm.memoryCategoryFilter.collectAsStateWithLifecycle()
    val doctorChecks by vm.doctorChecks.collectAsStateWithLifecycle()
    val integrationConfig by vm.integrationConfigState.collectAsStateWithLifecycle()
    val darkThemeEnabled by vm.darkThemeState.collectAsStateWithLifecycle()
    val bannerMessage by vm.bannerMessage.collectAsStateWithLifecycle()
    val isErrorBanner by vm.isErrorBanner.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableIntStateOf(0) }

    // Mandatory BackHandler on non-home custom tabs
    if (currentTab != 0) {
        BackHandler { currentTab = 0 }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AEGIS_DESTINATIONS.forEachIndexed { index, dest ->
                            NavigationBarItem(
                                selected = currentTab == index,
                                onClick = { currentTab = index },
                                icon = {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = stringResource(id = dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(id = dest.labelRes)) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        AEGIS_DESTINATIONS.forEachIndexed { index, dest ->
                            NavigationRailItem(
                                selected = currentTab == index,
                                onClick = { currentTab = index },
                                icon = {
                                    Icon(
                                        imageVector = dest.icon,
                                        contentDescription = stringResource(id = dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(id = dest.labelRes)) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 920.dp)
                    ) {
                        if (bannerMessage != null) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .testTag("global_status_banner"),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isErrorBanner) {
                                        MaterialTheme.colorScheme.errorContainer
                                    } else {
                                        MaterialTheme.colorScheme.primaryContainer
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = bannerMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isErrorBanner) {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { vm.clearBanner() }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Dismiss notification"
                                        )
                                    }
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (currentTab) {
                                0 -> MissionControlScreen(
                                    runsState = runsState,
                                    selectedRunId = selectedRunId,
                                    activeExecutingRunId = activeExecutingRunId,
                                    tasksState = tasksState,
                                    eventsState = eventsState,
                                    repoAstMap = repoAstMap,
                                    onSelectRun = vm::selectRun,
                                    onLaunchRun = vm::launchEngineeringRun,
                                    onResumeRun = vm::resumeSelectedRun,
                                    onSteerRun = vm::steerActiveRun,
                                    onCancelRun = vm::cancelActiveRun,
                                    onDeleteRun = vm::deleteRun
                                )

                                1 -> WorkspaceIdeScreen(
                                    filesState = workspaceFilesState,
                                    codeSearchOutput = codeSearchOutput,
                                    githubImportBusy = githubImportBusy,
                                    inlineAssistState = inlineAssistState,
                                    onSaveFile = vm::saveWorkspaceFile,
                                    onDeleteFile = vm::deleteWorkspaceFile,
                                    onSeedTemplate = vm::seedTemplate,
                                    onSearchCode = vm::executeWorkspaceSearch,
                                    onClearSearch = vm::clearWorkspaceSearch,
                                    onImportGitHub = vm::importGitHubRepository,
                                    onRunInlineAssist = vm::runInlineIdeAssist,
                                    onClearInlineAssist = vm::clearInlineIdeAssist
                                )

                                2 -> MemorySkillsScreen(
                                    memoriesState = filteredMemoriesState,
                                    searchQuery = memoryQuery,
                                    selectedCategory = memoryCategory,
                                    onSearchQueryChange = vm::setMemorySearchQuery,
                                    onSelectCategory = vm::setMemoryCategoryFilter,
                                    onSaveMemory = vm::saveMemoryEntry,
                                    onDeleteMemory = vm::deleteMemoryEntry,
                                    onBootstrapSkills = vm::bootstrapDefaultSkills,
                                    onImportKnowledge = vm::importGitHubKnowledge,
                                    knowledgeImportBusy = knowledgeImportBusy
                                )

                                3 -> SystemDoctorScreen(
                                    userEmail = currentUserEmail,
                                    doctorChecks = doctorChecks,
                                    runsState = runsState,
                                    integrationConfig = integrationConfig,
                                    darkThemeEnabled = darkThemeEnabled,
                                    onToggleDarkTheme = vm::setDarkThemeEnabled,
                                    onRunDoctor = vm::runDoctorChecks,
                                    onSaveIntegrations = vm::saveOutboundIntegrations,
                                    aiModelCatalog = aiModelCatalog,
                                    onLoadAiModels = vm::refreshAiModels,
                                    onSendTestPing = vm::sendTestWebhookPing,
                                    onSignOut = {
                                        signOutGoogle(
                                            credentialManager = credentialManager,
                                            scope = scope
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
