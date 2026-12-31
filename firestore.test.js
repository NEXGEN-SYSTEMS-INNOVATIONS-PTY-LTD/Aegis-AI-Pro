const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_engineer_1";
const BOB_UID = "bob_engineer_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any user workspace collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("workspace_files").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("runs").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace_files")
      .doc("file_1")
      .set({
        userId: ALICE_UID,
        path: "src/app.py",
        language: "python",
        content: "x = 1\n",
        diagnosticsReport: "Clean",
        diagnosticCount: 0,
        createdAt: ts,
        updatedAt: ts,
      })
  );
});

test("WorkspaceFile: Kotlin create, partial update, path-traversal block, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const fileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("workspace_files")
    .doc("src__auth_service_py");

  await assertSucceeds(
    fileRef.set({
      userId: ALICE_UID,
      path: "src/auth_service.py",
      language: "python",
      content: "def verify_token(tok: str) -> bool:\n    return len(tok) > 10\n",
      diagnosticsReport: "Static Diagnostics: clean",
      diagnosticCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update mirroring AegisFirestoreRepository.saveWorkspaceFile
  await assertSucceeds(
    fileRef.update({
      content: "def verify_token(tok: str) -> bool:\n    return len(tok) >= 16\n",
      diagnosticsReport: "Static Diagnostics: clean",
      diagnosticCount: 0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject path traversal (`..`), extra `@DocumentId` id field, and cross-user reads
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace_files")
      .doc("escape_file")
      .set({
        userId: ALICE_UID,
        path: "../etc/passwd",
        language: "python",
        content: "",
        diagnosticsReport: "",
        diagnosticCount: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace_files")
      .doc("extra_id_file")
      .set({
        id: "extra_id_file",
        userId: ALICE_UID,
        path: "src/extra.py",
        language: "python",
        content: "",
        diagnosticsReport: "",
        diagnosticCount: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace_files")
      .doc("src__auth_service_py")
      .get()
  );
});

test("EngineeringRun, RunTask & RunEvent: lifecycle, relational existence, terminal state locking, and query parity", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 8000);

  // Orphaned RunTask before parent run exists must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("run_tasks")
      .doc("orphan_task")
      .set({
        userId: ALICE_UID,
        runId: "missing_run",
        taskKey: "task_1",
        title: "Orphan",
        description: "Orphan task",
        verificationSpec: "pytest",
        dependsOn: [],
        status: "pending",
        attempts: 0,
        worktreeBranch: "",
        modelTier: "gemini-4-hydrogen",
        summary: "",
        lastError: "",
        orderIndex: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Create parent run
  const runRef = aliceDb.collection("users").doc(ALICE_UID).collection("runs").doc("run_2026_01");
  await assertSucceeds(
    runRef.set({
      userId: ALICE_UID,
      goal: "Harden OAuth2 PKCE token rotation with regression tests",
      status: "planning",
      effort: "high",
      parallelEnabled: true,
      reviewEnabled: true,
      taskCount: 0,
      completedTaskCount: 0,
      reviewRounds: 0,
      reviewVerdict: "pending",
      reviewSummary: "",
      unifiedDiff: "",
      auditReport: "",
      inputTokens: 0,
      outputTokens: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Create RunTask & RunEvent referencing existing run
  const taskRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("run_tasks")
    .doc("run_2026_01__task_1");
  await assertSucceeds(
    taskRef.set({
      userId: ALICE_UID,
      runId: "run_2026_01",
      taskKey: "task_1",
      title: "Add PKCE verifier check",
      description: "Enforce S256 challenge validation in token endpoint",
      verificationSpec: "Static AST & type check",
      dependsOn: [],
      status: "pending",
      attempts: 0,
      worktreeBranch: "aegis/run_2026_01/task_1",
      modelTier: "gemini-4-hydrogen",
      summary: "",
      lastError: "",
      orderIndex: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    taskRef.update({
      status: "completed",
      attempts: 1,
      summary: "Implemented S256 challenge validation cleanly.",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  const eventRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("run_events")
    .doc("evt_001");
  await assertSucceeds(
    eventRef.set({
      userId: ALICE_UID,
      runId: "run_2026_01",
      taskKey: "task_1",
      eventType: "thinking",
      title: "Adaptive Thinking",
      detail: "Analyzing token rotation TOCTOU window.",
      errorFlag: false,
      sequence: 1,
      createdAt: created,
    })
  );

  // RunEvent is append-only immutable
  await assertFails(
    eventRef.update({
      detail: "Tampered audit log",
    })
  );

  // Query parity matching Kotlin repository queries
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("run_tasks")
      .where("runId", "==", "run_2026_01")
      .get()
  );
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("run_events")
      .where("runId", "==", "run_2026_01")
      .get()
  );

  // Complete the run atomically with diff & report
  await assertSucceeds(
    runRef.update({
      status: "completed",
      taskCount: 1,
      completedTaskCount: 1,
      reviewRounds: 1,
      reviewVerdict: "approve",
      reviewSummary: "Verified constant-time S256 PKCE validation.",
      unifiedDiff: "diff --git a/src/auth.py b/src/auth.py\n+hmac.compare_digest(a, b)\n",
      auditReport: "# Aegis Report\nStatus: COMPLETED",
      inputTokens: 1450,
      outputTokens: 620,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Terminal state lock: once status == 'completed', further updates must be rejected
  await assertFails(
    runRef.update({
      reviewSummary: "Mutating locked completed run",
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("EngineeringMemory: CRUD, ghost-field shadow update rejection, and future timestamp rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 4000);
  const memRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("memories")
    .doc("mem_pkce");

  await assertSucceeds(
    memRef.set({
      userId: ALICE_UID,
      category: "invariant",
      title: "Constant-Time Digest Comparison",
      content: "All HMAC and PKCE verifiers must use hmac.compare_digest.",
      relatedFiles: "src/auth_service.py",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Shadow update with ghost field must fail
  await assertFails(
    memRef.update({
      content: "Updated",
      ghostAdminFlag: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Future timestamp must fail
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("memories")
      .doc("mem_future")
      .set({
        userId: ALICE_UID,
        category: "architecture",
        title: "Future Clock Skew",
        content: "Invalid future timestamp",
        relatedFiles: "",
        createdAt: new Date(Date.now() + 120000),
        updatedAt: new Date(Date.now() + 120000),
      })
  );
});
