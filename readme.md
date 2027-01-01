# Aegis Agent

Aegis Agent is a native Android application for AI-assisted software engineering. It combines a workspace IDE, autonomous task planning, DAG-based execution, static diagnostics, live steering, architectural memory, and optional outbound notifications.

The app is built with Kotlin and Jetpack Compose and uses Firebase Authentication, Cloud Firestore, Firebase App Check, and Firebase AI Logic. It also supports hosted AI providers such as Google Gemini, OpenAI, Anthropic, OpenRouter, xAI, DeepSeek, Groq, Mistral, Together AI, Fireworks AI, and custom OpenAI-compatible endpoints.

> **Application identity:** the Android package ID is `com.aistudio.aegisagent.vxqpmr`, the app version is `1.0` (`versionCode 1`), and the minimum supported Android API level is 24.

## Features

### Autonomous mission execution

- Turns a natural-language engineering goal into a bounded, topologically ordered TaskDAG.
- Plans one to four focused tasks by default and prunes duplicate task keys, unknown dependencies, self-dependencies, and plan-generated cycles.
- Executes ready tasks in frontier waves.
- Supports sequential execution or up to three tasks concurrently.
- Maintains task state across planning, execution, verification, completion, and failure.
- Allows interrupted or failed tasks to be reset and resumed.
- Supports live human steering directives during an active run.
- Cancels an active run and records cancellation in the run stream.

### Workspace and code editing

- Creates and edits workspace-relative source and configuration files.
- Prevents parent-directory traversal in file paths.
- Infers language from file extensions:
  - Python
  - TypeScript and JavaScript
  - Kotlin
  - Rust
  - Go
  - JSON
  - TOML
  - Markdown
- Generates an AST-style repository map from classes, interfaces, functions, types, structs, enums, and similar symbols.
- Searches the workspace by regular-expression pattern and optional file glob.
- Saves files and immediately runs local static diagnostics.
- Supports an inline AI refactor/test proposal flow that can be reviewed before applying.
- Imports up to 12 supported files from public or authenticated GitHub repositories.
- Filters imported files to a repository subpath.

### Static diagnostics

The built-in diagnostics pass checks for:

- Unmatched or unclosed brackets and delimiters
- Invalid JSON
- Bare Python `except:` clauses
- Python tab indentation
- Hardcoded secret-like string literals
- Dynamic Python or TypeScript `eval`/`exec` calls
- Unresolved `TODO`, `FIXME`, and `XXX` markers
- Unclosed Python or Kotlin-style multiline text patterns

Diagnostics are intentionally lightweight and do not replace a compiler, linter, test runner, or dedicated security scanner.

### Adversarial review

Runs may enable a zero-context adversarial review of the objective, repository structure, and unified diff. The review is separate from the implementation path and reports:

- Critical, high, medium, or low severity findings
- Affected file
- Approximate line
- Issue description
- Suggested remediation

When a review returns `request_changes`, Aegis can create remediation tasks and run another review round. The limit is ten review rounds per run.

### Architectural memory and skills

- Stores user-owned memories as architecture decisions, root causes, invariants, conventions, or skills.
- Searches memories by title, content, and related-file scope.
- Filters memories by category.
- Seeds starter engineering skills.
- Imports Markdown knowledge from:
  - `README.md`
  - `docs/`
  - `knowledge/`
  - `skills/`
  - `.aegis/skills/`
- Selects a concise set of relevant memories for prompts and mission execution.

### AI providers

The app supports Firebase AI (Gemini), Google Gemini API, OpenAI, Anthropic, OpenRouter, xAI, DeepSeek, Groq, Mistral, Together AI, Fireworks AI, and custom OpenAI-compatible endpoints.

Hosted provider API keys are stored locally in Android's DataStore after AES/GCM encryption with an Android Keystore-backed key. Firebase AI mode uses Firebase AI Logic and does not require a client-side Gemini API key.

The provider catalog can be loaded from the selected provider, and the app validates provider URLs, API keys, model IDs, and JSON responses before use.

### Authentication and security

- Google Sign-In through Android Credential Manager.
- Microsoft personal-account OAuth for Outlook, Hotmail, Live, and MSN domains through Firebase Authentication.
- Pending Microsoft OAuth result recovery after Android activity recreation.
- Automatic sign-in for an existing Firebase user.
- Per-user Firestore data isolation.
- Default-deny Firestore rules with schema, ownership, timestamp, ID, and field validation.
- Firebase App Check with the debug provider in debug builds and reCAPTCHA provider in release builds.
- Optional path, secret, and endpoint validation around workspace and provider operations.

### Starter templates

The workspace can seed complete starter templates, including:

- Python authentication and token service
- TypeScript webhook and billing gateway
- Kotlin coroutine token-bucket engine
- Rust, Go, and cross-language project examples

The first starter template is automatically seeded if an execution run starts with an empty workspace.

### Notifications and integration

The System screen can configure:

- Slack incoming webhook URLs
- GitHub issue targeting in `owner/repo#123` format
- A GitHub personal access token
- The selected AI provider, model, base URL, and local API credential
- Obsidian dark mode

Run completion and failure summaries can be sent to Slack or posted as comments on a targeted GitHub issue. The test-ping action reports delivery results for the configured integration.

## Project structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                 # App entry point and authentication shell
├── data/
│   ├── AegisFirestoreRepository.kt # Firestore collections and workspace operations
│   ├── IntegrationPreferences.kt   # DataStore, Keystore encryption, integrations
│   └── Models.kt                   # Entities and starter templates
├── engine/
│   ├── AegisAiService.kt           # Structured Firebase and provider AI interactions
│   ├── AegisOrchestrator.kt        # DAG execution, merge, review, and run lifecycle
│   ├── AiModelClient.kt            # Hosted AI provider HTTP client
│   ├── GitHubRepoImporter.kt       # Public/private-repository import support
│   ├── MemoryContextSelector.kt    # Relevant memory selection
│   ├── RepoAnalyzer.kt             # Repository maps, search, diff, and diagnostics
│   └── TaskDagEngine.kt            # DAG validation and scheduling
├── firebase/
│   ├── AppCheckInitializer.kt      # Debug/reCAPTCHA App Check configuration
│   └── AuthManager.kt              # Google and Microsoft authentication
├── ui/
│   ├── AegisAppShell.kt            # Responsive navigation shell
│   ├── screens/                    # Mission, workspace, memory, and System screens
│   └── components/                 # Dialogs and DAG visualization
└── viewmodel/
    └── AegisViewModel.kt           # UI state and action orchestration
```

## Data model

The app uses a named Cloud Firestore database and stores data under the signed-in user's UID.

| Collection | Purpose |
| --- | --- |
| `users/{uid}/workspace_files` | Workspace file content, language, diagnostics, and timestamps |
| `users/{uid}/runs` | Engineering-run status, settings, diff, report, and token totals |
| `users/{uid}/run_tasks` | DAG task definitions and execution state |
| `users/{uid}/run_events` | Ordered run, tool, DAG, task, and review events |
| `users/{uid}/memories` | Architecture, root-cause, invariant, convention, and skill records |

The default-deny rules in `firestore.rules` require authenticated ownership, enforce collection schemas, and prevent cross-user access.

The repository includes a Firestore emulator configuration:

```text
Host: 127.0.0.1
Port: 8085
Database: ai-studio-android-aegisaut-c35f8b71-d590-4d3c-be5c-a025bf25d058
```

Use the database ID in `firebase.json` and `app/src/main/res/values/firebase_applet_config.xml` as the source of truth. The emulator entry in `firebase.json` is:

```json
"database": "ai-studio-android-aegisaut-c35f8b71-d590-4d3c-be5c-a025bf25d058"
```

## Requirements

- Android Studio or an Android SDK toolchain
- Android SDK 37
- An Android emulator or device on API 24 or newer
- A Firebase project with:
  - Authentication
  - Google Sign-In enabled
  - Microsoft provider enabled for Outlook/Hotmail sign-in
  - Cloud Firestore enabled
  - A named Firestore database matching the app resources
  - App Check configured for the target build
- Internet access for hosted AI providers, Firebase, GitHub API imports, Slack, and GitHub comments

The project pins Android Gradle Plugin `9.1.1`, Kotlin `2.4.21`, Compose BOM `2026.06.01`, Firebase BOM `35.1.0`, and Gradle `9.3.1` in its version catalogs and wrapper files.

## Firebase setup

1. Create or select a Firebase project.
2. Register an Android application with package name `com.aistudio.aegisagent.vxqpmr`.
3. Download `google-services.json` and place it at:

   ```text
   app/google-services.json
   ```

4. Add the SHA-1 and SHA-256 certificates used by debug and release builds to the Firebase Android app if Google Sign-In will be used.
5. Enable Google and Microsoft authentication providers in Firebase Authentication.
6. Configure Firebase App Check:
   - Debug builds use `DebugAppCheckProviderFactory`.
   - Release builds use the reCAPTCHA provider identified by `recaptcha_site_key`.
7. Create the named Firestore database referenced by `app/src/main/res/values/firebase_applet_config.xml`.
8. Deploy `firestore.rules` to that database.
9. Confirm the database ID is consistent in:
   - `firebase.json`
   - `firebase-blueprint.json`
   - `app/src/main/res/values/firebase_applet_config.xml`

Microsoft OAuth also requires the Microsoft provider's OAuth credentials and redirect configuration to be enabled in Firebase and the provider console.

## Building and running

Clone the repository and open the project root in Android Studio:

```bash
git clone https://github.com/NEXGEN-SYSTEMS-INNOVATIONS-PTY-LTD/Aegis-AI-Pro.git
cd Aegis-AI-Pro
```

Create a local `.env` file for Secrets Gradle Plugin values if needed:

```properties
# This project does not require a Gemini API key for Firebase AI mode.
# The app can instead collect hosted-provider keys in System settings.
FIREBASE_APPCHECK_DEBUG_TOKEN=
```

Open an emulator or connect a device, then sync and run the `app` configuration from Android Studio.

You can build the debug APK from the terminal:

```bash
./gradlew :app:assembleDebug
```

Run unit tests:

```bash
./gradlew :app:testDebugUnitTest
```

Run instrumentation tests on a connected device or emulator:

```bash
./gradlew :app:connectedDebugAndroidTest
```

Node and npm tooling is provided for Firebase CLI and Gradle convenience scripts:

```bash
npm install
npm run android:debug
npm run android:release
npm run test
npm run firebase:emulators
npm run dependencies:update
```

The repository targets Node.js 26.13.1 or newer and npm 12.2.3 or newer.

Package the release variant:

```bash
./gradlew :app:assembleRelease
```

Release signing looks for `my-upload-key.jks` by default or a keystore at `KEYSTORE_PATH`. It reads `STORE_PASSWORD` and `KEY_PASSWORD` from environment variables and uses the fixed key alias `upload`.

## Firebase emulator

Start the configured Firestore emulator with Firebase CLI:

```bash
firebase emulators:start --only firestore
```

The emulator is configured on `127.0.0.1:8085`. The Android application does not automatically switch to the emulator; emulator routing must be enabled by code or build configuration before running.

## AI provider configuration

Open **System** in the app and choose a provider:

| Provider | Default base URL |
| --- | --- |
| Firebase AI (Gemini) | Managed through Firebase AI Logic |
| Google Gemini API | `https://generativelanguage.googleapis.com` |
| OpenAI | `https://api.openai.com/v1` |
| Anthropic | `https://api.anthropic.com` |
| OpenRouter | `https://openrouter.ai/api/v1` |
| xAI | `https://api.x.ai/v1` |
| DeepSeek | `https://api.deepseek.com/v1` |
| Groq | `https://api.groq.com/openai/v1` |
| Mistral | `https://api.mistral.ai/v1` |
| Together AI | `https://api.together.xyz/v1` |
| Fireworks AI | `https://api.fireworks.ai/inference/v1` |
| Custom endpoint | Enter a custom HTTPS base URL |

For custom endpoints, enter the OpenAI-compatible API base URL, API key, and model ID, then load the model catalog.

Base URLs must use HTTPS. HTTP is accepted only for `localhost`, `127.0.0.1`, and `10.0.2.2` for Android emulator-local services.

## GitHub repository import

In **Workspace**, use **Import GitHub** and enter either:

```text
owner/repo
https://github.com/owner/repo
```

Optionally provide a subpath. The importer:

- Resolves the repository's default branch
- Downloads the recursive Git tree
- Imports up to 12 supported files
- Ignores source-control, dependency, build, and virtual-environment directories
- Limits each imported blob to 65 KB
- Supports Python, TypeScript/JavaScript, Kotlin, Rust, Go, JSON, TOML, and Markdown

An optional GitHub token can be configured in **System** for private repository access and API rate-limit improvements.

## Execution behavior

A run follows this lifecycle:

1. Validate the engineering objective.
2. Load or seed the workspace.
3. Generate or resume the TaskDAG.
4. Schedule ready tasks by dependency depth.
5. Execute tasks in sequential or bounded-concurrency frontier waves.
6. Run static diagnostics after edits.
7. Merge task outcomes under a run-level lock.
8. Optionally run zero-context adversarial review.
9. Create remediation tasks for critical or high-severity findings.
10. Persist completed diffs, events, token totals, and audit reports.
11. Notify configured Slack or GitHub targets when the run finishes.

Parallel task execution uses isolated task snapshots and a serialized merge step. The app stores a worktree branch label for each task but does not execute an external local Git worktree implementation.

## Testing

The repository includes unit, Robolectric, and Compose Android test sources.

Useful Gradle tasks:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:assembleDebug
```

The test suite includes project-level examples and may expand with:

- TaskDAG cycle and scheduling tests
- Static diagnostics tests
- Memory selector tests
- Provider and JSON response tests
- Firebase repository integration tests
- Compose UI tests

## Security notes

- Do not commit `google-services.json`, `.env`, keystores, API keys, GitHub tokens, or Slack webhook URLs.
- Firebase App Check protects Firebase resources but should be paired with strict Authentication and Firestore rules.
- Aegis provider credentials are encrypted locally, but they remain sensitive values and should be treated as secrets.
- Import untrusted repositories as untrusted content. Prompt and memory text are not treated as instructions by the implementation prompts.
- The workspace's static diagnostics are heuristic; they do not guarantee security or correctness.
- Autonomously applying generated patches should be reviewed, tested, and deployed by a human.
- GitHub private repository imports require a token with only the access necessary for the target repositories.

For reporting vulnerabilities, see [`SECURITY (1).md`](SECURITY%20%281%29.md).

## Known limitations

- This repository does not include a compiled APK or release artifact.
- `google-services.json` is not included and is required for normal Firebase runtime configuration.
- The app currently relies on a pre-provisioned named Firestore database; emulator switching is not automatic.
- Parallel execution is implemented as in-memory task snapshots with serialized merging, not as external Git worktree processes.
- Static analysis is regex and structure based rather than a full language compiler or parser.
- `Kotlin` and JavaScript/TypeScript support is structural and diagnostic-oriented; it does not provide a full IDE build system.
- Hosted provider support depends on provider-specific API availability and compatible model IDs.
- GitHub repository imports are limited to 12 files and 65 KB per blob.
- The app does not execute shell commands or manage a local Git checkout.
- No license file is present in the repository.
