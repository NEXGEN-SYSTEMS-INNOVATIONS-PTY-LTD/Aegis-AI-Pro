package com.example.engine

import com.example.data.AegisFirestoreRepository
import com.example.data.EngineeringRun
import com.example.data.RunTask
import com.example.data.WorkspaceFile
import org.json.JSONArray
import org.json.JSONObject

data class StaticDiagnosticsResult(
    val warningCount: Int,
    val report: String
)

object RepoAnalyzer {

    private val pythonSymbolRegex = Regex("^(\\s*)(?:async\\s+def|def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)([^:]*):")
    private val tsSymbolRegex = Regex("^(\\s*)(?:export\\s+)?(?:default\\s+)?(?:abstract\\s+)?(?:async\\s+)?(class|interface|type|function|enum)\\s+([A-Za-z_$][A-Za-z0-9_$]*)")
    private val kotlinSymbolRegex = Regex("^(\\s*)(?:public\\s+|private\\s+|internal\\s+)?(?:data\\s+|sealed\\s+|suspend\\s+|inline\\s+)?(class|interface|object|fun)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val rustGoSymbolRegex = Regex("^(\\s*)(?:pub\\s+)?(?:async\\s+)?(fn|func|struct|enum|trait|type)\\s+([A-Za-z_][A-Za-z0-9_]*)")

    private val secretPatternRegex = Regex(
        "(?i)(?:api[_-]?key|secret[_-]?key|private[_-]?key|access[_-]?token)\\s*[:=]\\s*[\"'][A-Za-z0-9_\\-]{16,}[\"']"
    )
    private val dangerousExecRegex = Regex("\\b(?:eval|exec)\\s*\\(")

    fun runStaticDiagnostics(
        path: String,
        language: String,
        content: String
    ): StaticDiagnosticsResult {
        val issues = mutableListOf<String>()
        val lines = content.lines()

        // 1. Bracket / brace / parenthesis balance check (ignoring simple line comments)
        val stack = ArrayDeque<Pair<Char, Int>>()
        val matchingOpen = mapOf(')' to '(', ']' to '[', '}' to '{')
        var inTripleDouble = false
        var inTripleSingle = false

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            val trimmed = rawLine.trim()

            // Language-specific structural lint checks
            if (language == "python") {
                if (Regex("^except\\s*:").containsMatchIn(trimmed)) {
                    issues.add("$path:$lineNum: [PY-E722] Bare 'except:' swallows SystemExit/KeyboardInterrupt; catch explicit Exception.")
                }
                if (rawLine.startsWith("\t")) {
                    issues.add("$path:$lineNum: [PY-W191] Tab indentation detected; PEP-8 requires 4 spaces.")
                }
            }

            if (secretPatternRegex.containsMatchIn(rawLine)) {
                issues.add("$path:$lineNum: [SEC-001] Potential hardcoded secret literal detected.")
            }
            if ((language == "python" || language == "typescript") && dangerousExecRegex.containsMatchIn(rawLine)) {
                issues.add("$path:$lineNum: [SEC-002] Dynamic code execution ('eval'/'exec') flagged by security policy.")
            }
            if (Regex("\\b(?:TODO|FIXME|XXX)\\b").containsMatchIn(rawLine)) {
                issues.add("$path:$lineNum: [MAINT-001] Unresolved placeholder marker (TODO/FIXME).")
            }

            // Track multiline strings in Python/Kotlin so brackets inside docstrings don't false-positive
            var i = 0
            var inSingle = false
            var inDouble = false
            while (i < rawLine.length) {
                if (!inSingle && !inDouble && rawLine.startsWith("\"\"\"", i)) {
                    inTripleDouble = !inTripleDouble
                    i += 3
                    continue
                }
                if (language == "python" && !inSingle && !inDouble && rawLine.startsWith("'''", i)) {
                    inTripleSingle = !inTripleSingle
                    i += 3
                    continue
                }
                if (inTripleDouble || inTripleSingle) {
                    i++
                    continue
                }
                // Stop scanning rest of line on single-line comment outside strings
                if (!inSingle && !inDouble) {
                    if (language == "python" && rawLine[i] == '#') break
                    if (language != "python" && rawLine.startsWith("//", i)) break
                }
                val ch = rawLine[i]
                if (ch == '\\' && (inSingle || inDouble)) {
                    i += 2
                    continue
                }
                if (ch == '"' && !inSingle) {
                    inDouble = !inDouble
                } else if (ch == '\'' && !inDouble && language != "markdown") {
                    inSingle = !inSingle
                } else if (!inSingle && !inDouble && language != "markdown") {
                    when (ch) {
                        '(', '[', '{' -> stack.addLast(ch to lineNum)
                        ')', ']', '}' -> {
                            val expectedOpen = matchingOpen[ch]
                            val top = stack.removeLastOrNull()
                            if (top == null || top.first != expectedOpen) {
                                issues.add("$path:$lineNum: [SYNTAX-001] Unmatched closing '$ch'.")
                            }
                        }
                    }
                }
                i++
            }
        }

        if (inTripleDouble || inTripleSingle) {
            issues.add("$path:${lines.size}: [SYNTAX-002] Unclosed multiline triple-quoted string literal.")
        }
        while (stack.isNotEmpty()) {
            val (openChar, openLine) = stack.removeLast()
            issues.add("$path:$openLine: [SYNTAX-003] Unclosed '$openChar' delimiter.")
        }

        // Strict JSON syntax validation
        if (language == "json" && content.isNotBlank()) {
            try {
                val t = content.trim()
                if (t.startsWith("[")) {
                    JSONArray(t)
                } else {
                    JSONObject(t)
                }
            } catch (e: Exception) {
                issues.add("$path:1: [JSON-001] Invalid JSON syntax: ${e.message?.take(120)}")
            }
        }

        return if (issues.isEmpty()) {
            StaticDiagnosticsResult(warningCount = 0, report = "CLEAN (0 warnings)")
        } else {
            StaticDiagnosticsResult(
                warningCount = issues.size,
                report = issues.take(25).joinToString("\n")
            )
        }
    }

    fun generateRepoMap(files: List<WorkspaceFile>, maxChars: Int = 16_000): String {
        val map = files.associate { it.path to it.content }
        return generateRepoMapFromMap(map, maxChars)
    }

    fun generateRepoMapFromMap(filesMap: Map<String, String>, maxChars: Int = 16_000): String {
        if (filesMap.isEmpty()) return "(empty workspace)"
        val sb = StringBuilder()
        for ((path, content) in filesMap.toSortedMap()) {
            val lang = AegisFirestoreRepository.inferLanguage(path)
            val lineCount = content.lines().size
            val symbols = extractSymbols(lang, content)
            val block = buildString {
                append("$path ($lang, $lineCount lines)\n")
                if (symbols.isEmpty()) {
                    append("  (module / configuration file)\n")
                } else {
                    symbols.take(35).forEach { sym ->
                        append("  ").append(sym).append('\n')
                    }
                }
            }
            if (sb.length + block.length > maxChars) {
                sb.append("... [repository map truncated at budget] ...\n")
                break
            }
            sb.append(block)
        }
        return sb.toString().trimEnd()
    }

    fun extractSymbolOutline(language: String, content: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        content.lines().forEachIndexed { index, line ->
            val ln = index + 1
            when (language) {
                "python" -> {
                    pythonSymbolRegex.find(line)?.let { m ->
                        val indent = if (m.groupValues[1].isNotEmpty()) "  " else ""
                        out.add(ln to "${indent}${line.trim()}")
                    }
                }
                "typescript" -> {
                    tsSymbolRegex.find(line)?.let {
                        out.add(ln to line.trim().trimEnd('{').trim())
                    }
                }
                "kotlin" -> {
                    kotlinSymbolRegex.find(line)?.let {
                        out.add(ln to line.trim().trimEnd('{').trim())
                    }
                }
                "rust", "go" -> {
                    rustGoSymbolRegex.find(line)?.let {
                        out.add(ln to line.trim().trimEnd('{').trim())
                    }
                }
            }
        }
        return out
    }

    private fun extractSymbols(language: String, content: String): List<String> =
        extractSymbolOutline(language, content).map { (ln, sym) -> "L$ln: $sym" }

    fun searchCode(
        files: List<WorkspaceFile>,
        pattern: String,
        fileGlob: String? = null
    ): String {
        return searchCodeInMap(files.associate { it.path to it.content }, pattern, fileGlob)
    }

    fun searchCodeInMap(
        filesMap: Map<String, String>,
        pattern: String,
        fileGlob: String? = null
    ): String {
        if (pattern.isBlank()) return "Search pattern must not be empty."
        val regex = try {
            Regex(pattern, setOf(RegexOption.IGNORE_CASE))
        } catch (_: Exception) {
            Regex(Regex.escape(pattern), setOf(RegexOption.IGNORE_CASE))
        }
        val globRegex = fileGlob?.takeIf { it.isNotBlank() }?.let { glob ->
            val expr = glob.trim()
                .replace(".", "\\.")
                .replace("*", ".*")
                .replace("?", ".")
            runCatching { Regex(expr, RegexOption.IGNORE_CASE) }.getOrNull()
        }

        val matches = mutableListOf<String>()
        for ((path, content) in filesMap.toSortedMap()) {
            if (globRegex != null && !globRegex.containsMatchIn(path)) continue
            content.lines().forEachIndexed { index, line ->
                if (regex.containsMatchIn(line)) {
                    matches.add("$path:${index + 1}: ${line.trim()}")
                }
            }
            if (matches.size >= 80) break
        }
        return if (matches.isEmpty()) {
            "No matches found for '$pattern'."
        } else {
            matches.take(80).joinToString("\n")
        }
    }

    fun computeUnifiedDiff(
        beforeMap: Map<String, String>,
        afterMap: Map<String, String>
    ): String {
        val allPaths = (beforeMap.keys + afterMap.keys).sorted()
        val out = StringBuilder()

        for (path in allPaths) {
            val oldText = beforeMap[path]
            val newText = afterMap[path]
            if (oldText == newText) continue

            out.append("diff --git a/$path b/$path\n")
            when {
                oldText == null && newText != null -> {
                    out.append("new file mode 100644\n")
                    out.append("--- /dev/null\n")
                    out.append("+++ b/$path\n")
                    val newLines = newText.trimEnd('\n').lines()
                    out.append("@@ -0,0 +1,${newLines.size} @@\n")
                    newLines.forEach { out.append('+').append(it).append('\n') }
                }
                oldText != null && newText == null -> {
                    out.append("deleted file mode 100644\n")
                    out.append("--- a/$path\n")
                    out.append("+++ /dev/null\n")
                    val oldLines = oldText.trimEnd('\n').lines()
                    out.append("@@ -1,${oldLines.size} +0,0 @@\n")
                    oldLines.forEach { out.append('-').append(it).append('\n') }
                }
                oldText != null && newText != null -> {
                    out.append("--- a/$path\n")
                    out.append("+++ b/$path\n")
                    val oldLines = oldText.trimEnd('\n').lines()
                    val newLines = newText.trimEnd('\n').lines()
                    out.append(renderLineDiffHunks(oldLines, newLines))
                }
            }
        }
        return out.toString().trimEnd()
    }

    private sealed interface DiffEdit {
        data class Equal(val line: String, val oldIdx: Int, val newIdx: Int) : DiffEdit
        data class Delete(val line: String, val oldIdx: Int) : DiffEdit
        data class Insert(val line: String, val newIdx: Int) : DiffEdit
    }

    private fun renderLineDiffHunks(oldLines: List<String>, newLines: List<String>): String {
        // Guard matrix memory on huge files (>600 lines) with compact prefix/suffix slicing
        val maxMatrix = 550
        if (oldLines.size > maxMatrix || newLines.size > maxMatrix) {
            return buildString {
                append("@@ -1,${oldLines.size} +1,${newLines.size} @@\n")
                oldLines.forEach { append('-').append(it).append('\n') }
                newLines.forEach { append('+').append(it).append('\n') }
            }
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val edits = mutableListOf<DiffEdit>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    edits.add(DiffEdit.Equal(oldLines[i], i + 1, j + 1))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    edits.add(DiffEdit.Delete(oldLines[i], i + 1))
                    i++
                }
                else -> {
                    edits.add(DiffEdit.Insert(newLines[j], j + 1))
                    j++
                }
            }
        }
        while (i < m) {
            edits.add(DiffEdit.Delete(oldLines[i], i + 1))
            i++
        }
        while (j < n) {
            edits.add(DiffEdit.Insert(newLines[j], j + 1))
            j++
        }

        // Group changed edits with 2 lines of surrounding context
        val contextRadius = 2
        val changedIndices = edits.mapIndexedNotNull { idx, e -> if (e !is DiffEdit.Equal) idx else null }
        if (changedIndices.isEmpty()) return ""

        val ranges = mutableListOf<IntRange>()
        var curStart = (changedIndices.first() - contextRadius).coerceAtLeast(0)
        var curEnd = (changedIndices.first() + contextRadius).coerceAtMost(edits.lastIndex)

        for (idx in changedIndices.drop(1)) {
            val nextStart = (idx - contextRadius).coerceAtLeast(0)
            val nextEnd = (idx + contextRadius).coerceAtMost(edits.lastIndex)
            if (nextStart <= curEnd + 1) {
                curEnd = maxOf(curEnd, nextEnd)
            } else {
                ranges.add(curStart..curEnd)
                curStart = nextStart
                curEnd = nextEnd
            }
        }
        ranges.add(curStart..curEnd)

        val sb = StringBuilder()
        for (range in ranges) {
            val slice = edits.subList(range.first, range.last + 1)
            val oldStart = slice.firstNotNullOfOrNull {
                when (it) {
                    is DiffEdit.Equal -> it.oldIdx
                    is DiffEdit.Delete -> it.oldIdx
                    is DiffEdit.Insert -> null
                }
            } ?: 1
            val newStart = slice.firstNotNullOfOrNull {
                when (it) {
                    is DiffEdit.Equal -> it.newIdx
                    is DiffEdit.Insert -> it.newIdx
                    is DiffEdit.Delete -> null
                }
            } ?: 1
            val oldCount = slice.count { it is DiffEdit.Equal || it is DiffEdit.Delete }
            val newCount = slice.count { it is DiffEdit.Equal || it is DiffEdit.Insert }

            sb.append("@@ -$oldStart,$oldCount +$newStart,$newCount @@\n")
            for (edit in slice) {
                when (edit) {
                    is DiffEdit.Equal -> sb.append(' ').append(edit.line).append('\n')
                    is DiffEdit.Delete -> sb.append('-').append(edit.line).append('\n')
                    is DiffEdit.Insert -> sb.append('+').append(edit.line).append('\n')
                }
            }
        }
        return sb.toString()
    }

    fun renderAuditReport(
        runId: String,
        goal: String,
        status: String,
        effort: String,
        parallelEnabled: Boolean,
        tasks: List<RunTask>,
        reviewVerdict: String,
        reviewRounds: Int,
        reviewSummary: String,
        inputTokens: Int,
        outputTokens: Int,
        changedFilesCount: Int
    ): String = buildString {
        append("# Aegis Autonomous Delivery Report\n\n")
        append("- **Run ID**: `$runId`\n")
        append("- **Final Status**: `${status.uppercase()}`\n")
        append("- **Effort Tier**: `$effort` | **Parallel Worktrees**: `$parallelEnabled`\n")
        append("- **Changed Workspace Files**: `$changedFilesCount`\n")
        append("- **Adversarial Review**: `${reviewVerdict.uppercase()}` ($reviewRounds round(s))\n")
        append("- **Estimated Token Telemetry**: `$inputTokens` in / `$outputTokens` out\n\n")
        append("## Engineering Objective\n")
        append(goal.trim()).append("\n\n")
        append("## DAG Task Execution Summary\n")
        if (tasks.isEmpty()) {
            append("_No DAG tasks persisted._\n\n")
        } else {
            for (t in tasks.sortedBy { it.orderIndex }) {
                val badge = when (t.status) {
                    "completed" -> "[PASS]"
                    "failed" -> "[FAIL]"
                    else -> "[${t.status.uppercase()}]"
                }
                append("- **$badge `${t.taskKey}`** — ${t.title} ")
                append("_(tier: `${t.modelTier}`, attempts: ${t.attempts})_\n")
                if (t.summary.isNotBlank()) {
                    append("  - Summary: ${t.summary.trim()}\n")
                }
                if (t.lastError.isNotBlank()) {
                    append("  - Error: ${t.lastError.trim()}\n")
                }
            }
            append('\n')
        }
        append("## Zero-Context Principal Adversarial Review\n")
        append(reviewSummary.ifBlank { "Adversarial review not executed or skipped." }).append('\n')
    }
}
