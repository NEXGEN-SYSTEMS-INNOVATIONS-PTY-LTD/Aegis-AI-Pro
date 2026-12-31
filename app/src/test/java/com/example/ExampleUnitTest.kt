package com.example

import com.example.data.AegisFirestoreRepository
import com.example.data.EngineeringMemory
import com.example.data.RunTask
import com.example.engine.AiModelClient
import com.example.engine.AdversarialFinding
import com.example.engine.GitHubRepoImporter
import com.example.engine.MemoryContextSelector
import com.example.engine.PlannedTaskSpec
import com.example.engine.RepoAnalyzer
import com.example.engine.TaskDagEngine
import com.example.firebase.isMicrosoftConsumerEmail
import com.example.firebase.normalizeMicrosoftEmailHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun dagEngine_detectsAndScrubsCyclesDeterministically() {
        val cyclicPlan = listOf(
            PlannedTaskSpec("t1", "Task 1", "Desc 1", "Verify 1", listOf("t2")),
            PlannedTaskSpec("t2", "Task 2", "Desc 2", "Verify 2", listOf("t1"))
        )
        assertTrue(TaskDagEngine.hasCycle(cyclicPlan))

        val normalized = TaskDagEngine.validateAndNormalizePlan(cyclicPlan)
        assertEquals(2, normalized.size)
        assertFalse(TaskDagEngine.hasCycle(normalized))
    }

    @Test
    fun dagEngine_computesTopologicalLayersParallelFrontierAndRemediation() {
        val tasks = listOf(
            RunTask(id = "1", taskKey = "root_a", status = "completed", dependsOn = emptyList(), orderIndex = 0),
            RunTask(id = "2", taskKey = "branch_b", status = "pending", dependsOn = listOf("root_a"), orderIndex = 1),
            RunTask(id = "3", taskKey = "branch_c", status = "pending", dependsOn = listOf("root_a"), orderIndex = 2),
            RunTask(id = "4", taskKey = "join_d", status = "pending", dependsOn = listOf("branch_b", "branch_c"), orderIndex = 3)
        )

        val ready = TaskDagEngine.readyTasks(tasks)
        assertEquals(listOf("branch_b", "branch_c"), ready.map { it.taskKey })

        val layers = TaskDagEngine.computeTopologicalLayers(tasks)
        assertEquals(3, layers.size)
        assertEquals(listOf("root_a"), layers[0].map { it.taskKey })
        assertEquals(listOf("branch_b", "branch_c"), layers[1].map { it.taskKey })
        assertEquals(listOf("join_d"), layers[2].map { it.taskKey })

        val findings = listOf(
            AdversarialFinding(
                severity = "critical",
                file = "src/auth/token_service.py",
                line = 18,
                issue = "Non-constant-time digest comparison",
                fix = "Use hmac.compare_digest"
            ),
            AdversarialFinding(
                severity = "low",
                file = "README.md",
                line = 2,
                issue = "Minor phrasing",
                fix = "Optional polish"
            )
        )

        val remediations = TaskDagEngine.buildRemediationTasks(
            round = 1,
            findings = findings,
            existingTasks = tasks
        )
        assertEquals(1, remediations.size)
        assertEquals(listOf("root_a"), remediations.first().dependsOn)
        assertTrue(remediations.first().description.contains("hmac.compare_digest"))
    }

    @Test
    fun repoAnalyzer_runsStaticDiagnosticsAstOutlineSearchAndUnifiedDiff() {
        val cleanPy = """
            import hmac

            class Verifier:
                def check(self, a: str, b: str) -> bool:
                    return hmac.compare_digest(a, b)
        """.trimIndent()

        val cleanDiag = RepoAnalyzer.runStaticDiagnostics("src/verifier.py", "python", cleanPy)
        assertEquals(0, cleanDiag.warningCount)
        assertEquals("CLEAN (0 warnings)", cleanDiag.report)

        val rustSrc = "pub struct RingBuf {\n    cap: usize,\n}\npub fn create_ring() -> usize {\n    16\n}\n"
        val rustOutline = RepoAnalyzer.extractSymbolOutline("rust", rustSrc)
        assertEquals(2, rustOutline.size)
        assertTrue(rustOutline[0].second.contains("pub struct RingBuf"))
        assertTrue(rustOutline[1].second.contains("pub fn create_ring"))

        val brokenPy = "def broken(\n    try:\n        pass\n    except:\n        pass\n"
        val brokenDiag = RepoAnalyzer.runStaticDiagnostics("src/broken.py", "python", brokenPy)
        assertTrue(brokenDiag.warningCount >= 2)
        assertTrue(brokenDiag.report.contains("[PY-E722]"))
        assertTrue(brokenDiag.report.contains("[SYNTAX-003]"))

        val astMap = RepoAnalyzer.generateRepoMapFromMap(mapOf("src/verifier.py" to cleanPy))
        assertTrue(astMap.contains("class Verifier:"))
        assertTrue(astMap.contains("def check"))

        val searchOut = RepoAnalyzer.searchCodeInMap(
            mapOf("src/verifier.py" to cleanPy),
            "compare_digest",
            "*.py"
        )
        assertTrue(searchOut.contains("src/verifier.py:5:"))

        val diff = RepoAnalyzer.computeUnifiedDiff(
            beforeMap = mapOf("src/verifier.py" to "def check(a, b):\n    return a == b\n"),
            afterMap = mapOf("src/verifier.py" to "def check(a, b):\n    return hmac.compare_digest(a, b)\n")
        )
        assertTrue(diff.contains("diff --git a/src/verifier.py b/src/verifier.py"))
        assertTrue(diff.contains("-    return a == b"))
        assertTrue(diff.contains("+    return hmac.compare_digest(a, b)"))
    }

    @Test
    fun githubImporter_normalizesOwnerRepoSlugsAndUrls() {
        val importer = GitHubRepoImporter()
        assertEquals("pallets/itsdangerous", importer.parseOwnerRepo("https://github.com/pallets/itsdangerous.git"))
        assertEquals("keleshev/schema", importer.parseOwnerRepo("keleshev/schema/"))
    }

    @Test
    fun aiProviderCatalog_includesNativeAndOpenAiCompatibleProviders() {
        val providerIds = AiModelClient.providers.map { it.id }
        assertTrue(providerIds.containsAll(listOf("firebase", "gemini", "openai", "anthropic", "openrouter", "custom")))
        assertEquals(
            "https://api.groq.com/openai/v1",
            AiModelClient.provider("groq").defaultBaseUrl
        )
    }

    @Test
    fun memoryContextSelector_keepsSkillsAndRanksGoalRelevantKnowledge() {
        val memories = listOf(
            EngineeringMemory(id = "skill", category = "skill", title = "Security skill", content = "Validate all external input."),
            EngineeringMemory(id = "match", category = "architecture", title = "OAuth token rotation", content = "Rotate refresh tokens atomically."),
            EngineeringMemory(id = "other", category = "convention", title = "UI wording", content = "Use concise button labels.")
        )

        val selected = MemoryContextSelector.select(memories, goal = "Fix OAuth refresh token rotation", maxEntries = 2)

        assertEquals(2, selected.size)
        assertTrue(selected.any { it.id == "skill" })
        assertTrue(selected.any { it.id == "match" })
        assertFalse(selected.any { it.id == "other" })
    }

    @Test
    fun microsoftAuth_validatesEmailHintsAndRecognizesConsumerDomains() {
        assertEquals("dev@outlook.com", normalizeMicrosoftEmailHint("  Dev@Outlook.COM  "))
        assertEquals("alex@hotmail.com.au", normalizeMicrosoftEmailHint("alex@hotmail.com.au"))
        assertNull(normalizeMicrosoftEmailHint("   "))
        assertNull(normalizeMicrosoftEmailHint("not-an-email"))
        assertNull(normalizeMicrosoftEmailHint("bad@domain?evil=1"))

        assertTrue(isMicrosoftConsumerEmail("user@outlook.com"))
        assertTrue(isMicrosoftConsumerEmail("user@hotmail.com"))
        assertTrue(isMicrosoftConsumerEmail("user@live.com.au"))
        assertTrue(isMicrosoftConsumerEmail("user@msn.com"))
        assertTrue(isMicrosoftConsumerEmail("user@outlook.co.uk"))
        assertFalse(isMicrosoftConsumerEmail("user@gmail.com"))
        assertFalse(isMicrosoftConsumerEmail("invalid"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun pathSandbox_blocksPathTraversal() {
        AegisFirestoreRepository.normalizeSafePath("../../etc/passwd")
    }
}
