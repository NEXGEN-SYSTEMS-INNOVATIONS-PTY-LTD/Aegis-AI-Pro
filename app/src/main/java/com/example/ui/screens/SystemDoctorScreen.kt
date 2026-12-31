package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DoctorCheckResult
import com.example.data.EngineeringRun
import com.example.data.OutboundIntegrationConfig
import com.example.data.UiState
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun SystemDoctorScreen(
    userEmail: String,
    doctorChecks: List<DoctorCheckResult>,
    runsState: UiState<List<EngineeringRun>>,
    integrationConfig: OutboundIntegrationConfig,
    darkThemeEnabled: Boolean,
    onToggleDarkTheme: (Boolean) -> Unit,
    onRunDoctor: () -> Unit,
    onSaveIntegrations: (OutboundIntegrationConfig) -> Unit,
    onSendTestPing: () -> Unit,
    onSignOut: () -> Unit
) {
    var slackUrl by rememberSaveable { mutableStateOf(integrationConfig.slackWebhookUrl) }
    var githubTarget by rememberSaveable { mutableStateOf(integrationConfig.githubRepoTarget) }
    var githubToken by rememberSaveable { mutableStateOf(integrationConfig.githubPersonalToken) }

    LaunchedEffect(integrationConfig) {
        slackUrl = integrationConfig.slackWebhookUrl
        githubTarget = integrationConfig.githubRepoTarget
        githubToken = integrationConfig.githubPersonalToken
    }

    val runs = (runsState as? UiState.Success)?.data.orEmpty()
    val totalIn = runs.sumOf { it.inputTokens }
    val totalOut = runs.sumOf { it.outputTokens }
    val completedRuns = runs.count { it.status == "completed" }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("system_doctor_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(id = R.string.doctor_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onRunDoctor,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("run_doctor_checks_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.HealthAndSafety,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(id = R.string.doctor_run_checks))
                }
            }
        }

        // Aggregate Telemetry Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "AEGIS SESSION TELEMETRY",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Operator: $userEmail",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Runs Recorded: ${runs.size} ($completedRuns verified) • Cumulative Tokens: $totalIn in / $totalOut out",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Firebase AI Logic Tier Cost: $0.00 AUD (App Check Attested Quota)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(id = R.string.doctor_theme_toggle),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Switch(
                            checked = darkThemeEnabled,
                            onCheckedChange = onToggleDarkTheme,
                            modifier = Modifier.testTag("theme_dark_mode_switch")
                        )
                    }
                }
            }
        }

        // Aegis Doctor Health Checks
        items(doctorChecks, key = { it.name }) { check ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (check.passed) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = if (check.passed) "Check passed" else "Optional check",
                        tint = if (check.passed) {
                            MaterialTheme.colorScheme.tertiary
                        } else if (check.required) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.secondary
                        }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = check.name,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = check.detail,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Outbound Slack & GitHub REST Webhook Configuration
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
                    Text(
                        text = "OUTBOUND SLACK & GITHUB ISSUE NOTIFICATIONS",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = slackUrl,
                        onValueChange = { slackUrl = it },
                        label = { Text("Slack Incoming Webhook URL (https://hooks.slack.com/...)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slack_webhook_input")
                    )
                    OutlinedTextField(
                        value = githubTarget,
                        onValueChange = { githubTarget = it },
                        label = { Text("GitHub Issue Target (owner/repo#123)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_target_input")
                    )
                    OutlinedTextField(
                        value = githubToken,
                        onValueChange = { githubToken = it },
                        label = { Text("GitHub Fine-Grained Token (issues:write)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_token_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveIntegrations(
                                    OutboundIntegrationConfig(
                                        slackWebhookUrl = slackUrl,
                                        githubRepoTarget = githubTarget,
                                        githubPersonalToken = githubToken
                                    )
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_integrations_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(id = R.string.integrations_save))
                        }
                        OutlinedButton(
                            onClick = onSendTestPing,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("test_webhook_ping_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(id = R.string.integrations_test_ping))
                        }
                    }
                }
            }
        }

        // Google Sign-Out Button
        item {
            OutlinedButton(
                onClick = onSignOut,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(id = R.string.doctor_sign_out))
            }
        }
    }
}
