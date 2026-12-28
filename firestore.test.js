const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_ace_123";
const BOB_UID = "bob_ace_456";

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

test("Unauthenticated user cannot read or write any sync collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("question_progress").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("active_sessions").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("translation_reports").get()
  );

  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("question_progress")
      .doc("q_59")
      .set({
        questionNumber: 59,
        everFailed: true,
        currentStatus: "FAILED",
        manualOverride: "FORCED_FAILED",
        attempts: 1,
        correctCount: 0,
        clientUpdatedAt: Date.now(),
        createdAt: now,
        updatedAt: now,
      })
  );
});

test("QuestionProgress: owner create, partial update, shadow field & cross-user rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  const aliceRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("question_progress")
    .doc("q_59");

  await assertSucceeds(
    aliceRef.set({
      questionNumber: 59,
      everFailed: false,
      currentStatus: "CORRECT",
      manualOverride: "NONE",
      attempts: 1,
      correctCount: 1,
      clientUpdatedAt: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update: mark manually as failed
  await assertSucceeds(
    aliceRef.update({
      everFailed: true,
      currentStatus: "FAILED",
      manualOverride: "FORCED_FAILED",
      attempts: 1,
      correctCount: 1,
      clientUpdatedAt: 1700000005000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // List own progress succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("question_progress").get()
  );

  // Cross-user read & write denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("question_progress").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("question_progress")
      .doc("q_59")
      .update({ manualOverride: "NONE", updatedAt: new Date(Date.now() - 500) })
  );

  // Reject ghost field, @DocumentId "id" field, and immutable createdAt tampering
  await assertFails(
    aliceRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("question_progress")
      .doc("q_61")
      .set({
        id: "q_61",
        questionNumber: 61,
        everFailed: false,
        currentStatus: "CORRECT",
        manualOverride: "NONE",
        attempts: 1,
        correctCount: 1,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("question_progress")
      .doc("q_62")
      .set({
        questionNumber: 62,
        everFailed: false,
        currentStatus: "CORRECT",
        manualOverride: "NONE",
        attempts: 1,
        correctCount: 1,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
        isAdmin: true,
      })
  );
});

test("TestSession: owner create, step update, completion lock & bounds validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const sessRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("active_sessions")
    .doc("sess_001");

  await assertSucceeds(
    sessRef.set({
      mode: "PRACTICE",
      poolType: "ALL",
      selectionType: "RANDOM",
      questionNumbers: [1, 59, 96],
      currentIndex: 0,
      answersMap: {},
      revealedNumbers: [],
      displayLanguage: "EN",
      completed: false,
      clientUpdatedAt: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Advance question, switch language to ES, record answer
  await assertSucceeds(
    sessRef.update({
      currentIndex: 1,
      answersMap: { "1": "C", "59": "C" },
      revealedNumbers: [1, 59],
      displayLanguage: "ES",
      clientUpdatedAt: 1700000010000,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Complete session
  await assertSucceeds(
    sessRef.update({
      currentIndex: 2,
      completed: true,
      clientUpdatedAt: 1700000020000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state lock: updating a completed session must fail
  await assertFails(
    sessRef.update({
      completed: false,
      currentIndex: 0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // UNANSWERED_ONLY poolType is allowed
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("active_sessions")
      .doc("sess_unanswered")
      .set({
        mode: "PRACTICE",
        poolType: "UNANSWERED_ONLY",
        selectionType: "ALL_QUESTIONS",
        questionNumbers: [1, 59],
        currentIndex: 0,
        answersMap: {},
        revealedNumbers: [],
        displayLanguage: "EN",
        completed: false,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Unknown poolType is rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("active_sessions")
      .doc("sess_bad_pool")
      .set({
        mode: "PRACTICE",
        poolType: "UNKNOWN",
        selectionType: "ALL_QUESTIONS",
        questionNumbers: [1],
        currentIndex: 0,
        answersMap: {},
        revealedNumbers: [],
        displayLanguage: "EN",
        completed: false,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Future timestamp tampering fails
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("active_sessions")
      .doc("sess_future")
      .set({
        mode: "EXAM",
        poolType: "FAILED_ONLY",
        selectionType: "ALL_QUESTIONS",
        questionNumbers: [59],
        currentIndex: 0,
        answersMap: {},
        revealedNumbers: [],
        displayLanguage: "EN",
        completed: false,
        clientUpdatedAt: 1700000000000,
        createdAt: new Date(Date.now() + 60000),
        updatedAt: created,
      })
  );
});

test("TranslationReport: create, edit note while OPEN, mark REVIEWED terminal lock & cross-user deny", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const reportRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("translation_reports")
    .doc("tr_59_abc");

  await assertSucceeds(
    reportRef.set({
      questionNumber: 59,
      affectedPart: "OPTIONS",
      userNote: "La opcion B traduce mal 'managed instance group'.",
      questionTextEn: "English text sample",
      questionTextEs: "Texto de muestra en espanol",
      optionsSnapshotEn: "A: One\nB: Two",
      optionsSnapshotEs: "A: Uno\nB: Dos",
      status: "OPEN",
      clientUpdatedAt: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Edit note while OPEN succeeds
  await assertSucceeds(
    reportRef.update({
      affectedPart: "BOTH",
      userNote: "Actualizado: tambien en el enunciado.",
      clientUpdatedAt: 1700000005000,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Mark REVIEWED succeeds
  await assertSucceeds(
    reportRef.update({
      status: "REVIEWED",
      clientUpdatedAt: 1700000010000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Once REVIEWED, edits are locked
  await assertFails(
    reportRef.update({
      status: "OPEN",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot list or delete Alice's reports
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("translation_reports").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("translation_reports")
      .doc("tr_59_abc")
      .delete()
  );

  // Alice can delete her own report
  await assertSucceeds(reportRef.delete());
});

test("Multi-exam: optional examId allowed on create, immutable on update, and invalid format rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  const pcaProgressRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("question_progress")
    .doc("pca__q_12");

  await assertSucceeds(
    pcaProgressRef.set({
      examId: "pca",
      questionNumber: 12,
      everFailed: false,
      currentStatus: "CORRECT",
      manualOverride: "NONE",
      attempts: 1,
      correctCount: 1,
      clientUpdatedAt: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid update without touching examId succeeds
  await assertSucceeds(
    pcaProgressRef.update({
      everFailed: true,
      currentStatus: "FAILED",
      manualOverride: "FORCED_FAILED",
      clientUpdatedAt: 1700000002000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Tampering with examId on update must fail
  await assertFails(
    pcaProgressRef.update({
      examId: "ace",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Invalid examId characters fail on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("active_sessions")
      .doc("sess_bad_exam")
      .set({
        examId: "pca/invalid",
        mode: "PRACTICE",
        poolType: "ALL",
        selectionType: "RANDOM",
        questionNumbers: [1, 2],
        currentIndex: 0,
        answersMap: {},
        revealedNumbers: [],
        displayLanguage: "EN",
        completed: false,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Valid multi-exam session & translation report succeed
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("active_sessions")
      .doc("sess_pca_001")
      .set({
        examId: "pca",
        mode: "EXAM",
        poolType: "ALL",
        selectionType: "ALL_QUESTIONS",
        questionNumbers: [12, 13],
        currentIndex: 0,
        answersMap: {},
        revealedNumbers: [],
        displayLanguage: "EN",
        completed: false,
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("translation_reports")
      .doc("tr_pca_12_xyz")
      .set({
        examId: "pca",
        questionNumber: 12,
        affectedPart: "QUESTION",
        userNote: "Nota de traduccion PCA",
        questionTextEn: "PCA Question",
        questionTextEs: "Pregunta PCA",
        optionsSnapshotEn: "A: One",
        optionsSnapshotEs: "A: Uno",
        status: "OPEN",
        clientUpdatedAt: 1700000000000,
        createdAt: created,
        updatedAt: created,
      })
  );
});

